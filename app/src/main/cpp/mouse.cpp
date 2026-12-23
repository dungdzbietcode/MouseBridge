#include <jni.h>
#include <fcntl.h>
#include <poll.h>
#include <unistd.h>
#include <cerrno>
#include <cstring>
#include <ctime>
#include <string>
#include <atomic>
#include <thread>
#include <linux/uinput.h>
#include <sys/ioctl.h>
#include <linux/input.h>

static bool has(const unsigned char* bits, int code) {
    return bits[code / 8] & (1 << (code % 8));
}

static int findMouse(std::string& path) {
    for (int i = 0; i < 32; i++) {
        std::string p = "/dev/input/event" + std::to_string(i);
        int fd = open(p.c_str(), O_RDONLY | O_NONBLOCK);
        if (fd < 0) continue;
        unsigned char key[KEY_MAX / 8 + 1] = {0};
        unsigned char rel[REL_MAX / 8 + 1] = {0};
        ioctl(fd, EVIOCGBIT(EV_KEY, sizeof(key)), key);
        ioctl(fd, EVIOCGBIT(EV_REL, sizeof(rel)), rel);
        char name[128] = {0};
        ioctl(fd, EVIOCGNAME(sizeof(name) - 1), name);
        if (strcmp(name, "MouseBridge Virtual") != 0 && has(key, BTN_RIGHT) && has(rel, REL_X)) {
            path = p;
            return fd;
        }
        close(fd);
    }
    return -1;
}

static std::atomic<bool> running{false};
static std::thread worker;

static std::atomic<int> rotation{1};

// Ngon tay ao ghi vao man cam ung that (slot 9) de dung chung voi ngon that
struct Touch {
    int fd = -1, w = 720, h = 1600, sx = 0, sy = 0, rot = 1, id = 60000;
    bool down = false;

    void emit(int type, int code, int value) {
        input_event e = {};
        e.type = type;
        e.code = code;
        e.value = value;
        if (write(fd, &e, sizeof(e)) < 0) return;
    }

    bool openScreen() {
        for (int i = 0; i < 32; i++) {
            std::string p = "/dev/input/event" + std::to_string(i);
            int f = open(p.c_str(), O_RDWR | O_NONBLOCK);
            if (f < 0) continue;
            unsigned char prop[INPUT_PROP_MAX / 8 + 1] = {0};
            input_absinfo x = {}, y = {};
            ioctl(f, EVIOCGPROP(sizeof(prop)), prop);
            if (has(prop, INPUT_PROP_DIRECT) && ioctl(f, EVIOCGABS(ABS_MT_POSITION_X), &x) == 0
                && ioctl(f, EVIOCGABS(ABS_MT_POSITION_Y), &y) == 0 && x.maximum > 0 && y.maximum > 0) {
                fd = f;
                w = x.maximum + 1;
                h = y.maximum + 1;
                return true;
            }
            close(f);
        }
        return false;
    }

    int width() const { return rot % 2 ? h : w; }
    int height() const { return rot % 2 ? w : h; }

    void position() {
        int x = sx, y = sy;
        if (rot == 1) { x = w - 1 - sy; y = sx; }
        if (rot == 2) { x = w - 1 - sx; y = h - 1 - sy; }
        if (rot == 3) { x = sy; y = h - 1 - sx; }
        emit(EV_ABS, ABS_MT_POSITION_X, x);
        emit(EV_ABS, ABS_MT_POSITION_Y, y);
    }

    void press() {
        rot = rotation;
        sx = width() * 72 / 100;
        sy = height() * 40 / 100;
        if (++id > 65000) id = 60000;
        emit(EV_ABS, ABS_MT_SLOT, 9);
        emit(EV_ABS, ABS_MT_TRACKING_ID, id);
        position();
        emit(EV_ABS, ABS_MT_TOUCH_MAJOR, 6);
        emit(EV_KEY, BTN_TOUCH, 1);
        emit(EV_KEY, BTN_TOOL_FINGER, 1);
        emit(EV_SYN, SYN_REPORT, 0);
        down = true;
    }

    void release() {
        if (!down) return;
        emit(EV_ABS, ABS_MT_SLOT, 9);
        emit(EV_ABS, ABS_MT_TRACKING_ID, -1);
        emit(EV_KEY, BTN_TOUCH, 0);
        emit(EV_KEY, BTN_TOOL_FINGER, 0);
        emit(EV_SYN, SYN_REPORT, 0);
        down = false;
    }

    void move(int dx, int dy) {
        int nx = sx + dx, ny = sy + dy;
        // Cham mep vung xoay thi nhac ngon va dat lai
        if (nx < width() / 2 || nx > width() * 95 / 100 || ny < height() / 10 || ny > height() * 9 / 10) {
            release();
            usleep(10000);
            press();
            usleep(10000);
            nx = sx + dx;
            ny = sy + dy;
        }
        sx = nx;
        sy = ny;
        emit(EV_ABS, ABS_MT_SLOT, 9);
        position();
        emit(EV_SYN, SYN_REPORT, 0);
    }
};

static Touch touch;

static int makeVirtual() {
    int ui = open("/dev/uinput", O_WRONLY | O_NONBLOCK);
    if (ui < 0) return -1;
    ioctl(ui, UI_SET_EVBIT, EV_KEY);
    ioctl(ui, UI_SET_EVBIT, EV_REL);
    for (int b : {BTN_LEFT, BTN_MIDDLE, BTN_SIDE, BTN_EXTRA, BTN_FORWARD, BTN_BACK, BTN_TASK})
        ioctl(ui, UI_SET_KEYBIT, b);
    for (int r : {REL_X, REL_Y, REL_WHEEL, REL_HWHEEL})
        ioctl(ui, UI_SET_RELBIT, r);
    uinput_setup us = {};
    us.id.bustype = BUS_VIRTUAL;
    us.id.vendor = 0x1234;
    us.id.product = 0x5678;
    strcpy(us.name, "MouseBridge Virtual");
    if (ioctl(ui, UI_DEV_SETUP, &us) != 0 || ioctl(ui, UI_DEV_CREATE) != 0) {
        close(ui);
        return -1;
    }
    return ui;
}

static bool leftHeld(int fd) {
    unsigned char state[KEY_MAX / 8 + 1] = {0};
    ioctl(fd, EVIOCGKEY(sizeof(state)), state);
    return has(state, BTN_LEFT);
}

static void forward(int fd, int ui) {
    pollfd pf = {fd, POLLIN, 0};
    int dx = 0, dy = 0;
    while (running) {
        if (poll(&pf, 1, 200) <= 0) continue;
        if (pf.revents & (POLLERR | POLLHUP)) break;
        input_event ev;
        while (read(fd, &ev, sizeof(ev)) == sizeof(ev)) {
            if (ev.type == EV_KEY && ev.code == BTN_RIGHT) {
                if (ev.value == 1) { dx = dy = 0; touch.press(); }
                else if (ev.value == 0) touch.release();
                continue;
            }
            if (touch.down) {
                if (ev.type == EV_REL && ev.code == REL_X) dx += ev.value;
                if (ev.type == EV_REL && ev.code == REL_Y) dy += ev.value;
                if (ev.type == EV_SYN && (dx || dy)) { touch.move(dx, dy); dx = dy = 0; }
                // Van cho nha nut chuot trai, con lai bo qua khi dang xoay
                if (!(ev.type == EV_SYN || (ev.type == EV_KEY && ev.value == 0))) continue;
            }
            if (ev.type == EV_KEY || ev.type == EV_REL || ev.type == EV_SYN) {
                if (write(ui, &ev, sizeof(ev)) < 0) running = false;
            }
        }
    }
    running = false;
    touch.release();
    close(touch.fd);
    ioctl(fd, EVIOCGRAB, 0);
    close(fd);
    ioctl(ui, UI_DEV_DESTROY);
    close(ui);
}

static void stopBridge() {
    running = false;
    if (worker.joinable()) worker.join();
}

static std::string startBridge() {
    stopBridge();
    std::string path;
    int fd = findMouse(path);
    if (fd < 0) return "Khong tim thay chuot";
    if (!touch.openScreen()) {
        close(fd);
        return "Khong mo duoc man cam ung";
    }
    int ui = makeVirtual();
    if (ui < 0) {
        std::string err = strerror(errno);
        close(fd);
        close(touch.fd);
        return "UINPUT LOI: " + err;
    }
    for (int i = 0; i < 100 && leftHeld(fd); i++) usleep(20000);
    usleep(500000);
    if (ioctl(fd, EVIOCGRAB, 1) != 0) {
        std::string err = strerror(errno);
        close(fd);
        close(ui);
        close(touch.fd);
        return "GRAB LOI: " + err;
    }
    running = true;
    worker = std::thread(forward, fd, ui);
    return "DANG BAT (" + path + "), giu chuot phai de xoay";
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_dung_mousebridge_Native_start(JNIEnv* env, jobject) {
    return env->NewStringUTF(startBridge().c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_dung_mousebridge_Native_setRotation(JNIEnv*, jobject, jint r) {
    rotation = r;
}

extern "C" JNIEXPORT void JNICALL
Java_com_dung_mousebridge_Native_stop(JNIEnv*, jobject) {
    stopBridge();
}

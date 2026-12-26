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

static JavaVM* vm = nullptr;
static jobject injector = nullptr;
static jmethodID injectId = nullptr;

// Ngon tay ao: gui cho Java bom su kien cham
struct Touch {
    JNIEnv* env = nullptr;
    bool down = false;

    void send(int action, int dx, int dy) {
        if (!env) return;
        env->CallVoidMethod(injector, injectId, action, dx, dy);
        if (env->ExceptionCheck()) env->ExceptionClear();
    }
    void press() { send(0, 0, 0); down = true; }
    void release() { if (down) send(1, 0, 0); down = false; }
    void move(int dx, int dy) { send(2, dx, dy); }
    void lag() { send(3, 0, 0); }
    void bounce(int gap) { send(4, gap, 0); }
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

// Hoi thang kernel: nut nay co dang duoc giu that khong
static bool held(int fd, int code) {
    unsigned char state[KEY_MAX / 8 + 1] = {0};
    ioctl(fd, EVIOCGKEY(sizeof(state)), state);
    return has(state, code);
}

static long nowMs() {
    timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec * 1000L + t.tv_nsec / 1000000;
}

static void emit(int ui, int type, int code, int value) {
    input_event ev = {};
    ev.type = type;
    ev.code = code;
    ev.value = value;
    if (write(ui, &ev, sizeof(ev)) < 0) running = false;
}

static const int BUTTONS[] = {BTN_LEFT, BTN_MIDDLE, BTN_SIDE, BTN_EXTRA, BTN_FORWARD, BTN_BACK, BTN_TASK};

// Nha tren chuot ao moi nut ma chuot that khong con giu
// (khong hoi kernel bang EVIOCGKEY o day: no vut luon lenh bam dang cho trong hang doi)
static void syncButtons(const bool* phys, int ui) {
    for (int b : BUTTONS)
        if (!phys[b]) emit(ui, EV_KEY, b, 0);  // kernel tu bo qua nut chua bam
    emit(ui, EV_SYN, SYN_REPORT, 0);
}

// Chuot lo: nha roi "giu lai" trong khoang nay thi coi nhu chua nha
static const int DEBOUNCE_MS = 150;

static long long evMs(const input_event& e) {
    return (long long)e.time.tv_sec * 1000 + e.time.tv_usec / 1000;
}

static void forward(int fd, int ui) {
    pollfd pf = {fd, POLLIN, 0};
    int dx = 0, dy = 0;
    long last = 0, lastSent = 0;
    bool phys[KEY_CNT] = {false};  // nut dang giu tren chuot that
    bool lost = false;
    int rx = 0, ry = 0;        // chuot di chuyen tu lan ghi nhat ky truoc
    long sampled = 0;
    long long edgeAt = 0;      // gio kernel cua lan bam/nha chuot phai truoc
    long releaseAt = 0;        // khac 0: chuot vua bao nha, dang cho xem co giu lai ngay khong
    long long releasedAt = 0;  // gio kernel cua lan nha do
    vm->AttachCurrentThread(&touch.env, nullptr);
    auto endDrag = [&] {  // nha that
        releaseAt = 0;
        dx = dy = 0;  // chuyen dong sau khi nha khong duoc xoay camera
        touch.release();
        syncButtons(phys, ui);
    };
    auto right = [&](bool pressed, long long at) {
        if (pressed && releaseAt) {
            if (at - releasedAt <= DEBOUNCE_MS) {  // chuot nhay: keo tiep
                releaseAt = 0;
                touch.bounce((int)(at - releasedAt));
                return;
            }
            endDrag();
        }
        if (pressed && !touch.down) {
            dx = dy = 0;
            // Day het su kien cu ra chuot ao truoc, khong de no chen ngang cu keo
            emit(ui, EV_SYN, SYN_REPORT, 0);
            long wait = 30 - (nowMs() - lastSent);
            if (wait > 0) usleep(wait * 1000);
            touch.press();
        } else if (!pressed && touch.down && !releaseAt) {
            if (dx || dy) touch.move(dx, dy);
            dx = dy = 0;
            releaseAt = nowMs() + DEBOUNCE_MS;
            releasedAt = at;
        }
    };
    while (running) {
        int ready = poll(&pf, 1, releaseAt ? 10 : (dx || dy) ? 4 : 50);
        // Gom chuyen dong, moi 16ms (1 khung hinh) moi gui 1 lan
        if (touch.down && !releaseAt && (dx || dy) && nowMs() - last >= 16) {
            touch.move(dx, dy);
            dx = dy = 0;
            last = nowMs();
        }
        if (ready > 0 && (pf.revents & (POLLERR | POLLHUP))) break;
        input_event ev;
        while (ready > 0 && read(fd, &ev, sizeof(ev)) == sizeof(ev)) {
            if (ev.type == EV_SYN && ev.code == SYN_DROPPED) {  // may lag, kernel vut bot su kien
                lost = true;
                touch.lag();
                continue;
            }
            if (lost) {  // chi luc nay moi hoi kernel trang thai that cua cac nut
                if (ev.type != EV_SYN || ev.code != SYN_REPORT) continue;
                lost = false;
                unsigned char state[KEY_MAX / 8 + 1] = {0};
                ioctl(fd, EVIOCGKEY(sizeof(state)), state);
                for (int k : BUTTONS) phys[k] = has(state, k);
                if (!touch.down) syncButtons(phys, ui);
                right(has(state, BTN_RIGHT), evMs(ev));
                continue;
            }
            if (ev.type == EV_KEY) phys[ev.code] = ev.value != 0;
            if (ev.type == EV_REL && ev.code == REL_X) rx += ev.value;
            if (ev.type == EV_REL && ev.code == REL_Y) ry += ev.value;
            if (ev.type == EV_KEY && ev.code == BTN_RIGHT) {
                if (ev.value != 2) {
                    long long at = evMs(ev);
                    touch.send(5, ev.value, edgeAt ? (int)(at - edgeAt) : 0);
                    edgeAt = at;
                    right(ev.value == 1, at);
                }
                continue;
            }
            // Vua nha phai da bam nut khac: nha that luon, khong de mat cu bam
            if (releaseAt && ev.type == EV_KEY && ev.value == 1) endDrag();
            if (touch.down) {
                if (ev.type == EV_REL && ev.code == REL_X) dx += ev.value;
                if (ev.type == EV_REL && ev.code == REL_Y) dy += ev.value;
                // Khong gui gi cho chuot ao khi dang xoay (Android se huy cu keo)
                continue;
            }
            if (ev.type == EV_KEY || ev.type == EV_REL || ev.type == EV_SYN) {
                if (write(ui, &ev, sizeof(ev)) < 0) running = false;
                if (ev.type != EV_SYN) lastSent = nowMs();
            }
        }
        if (releaseAt && nowMs() >= releaseAt) endDrag();  // khong giu lai -> nha that
        if (nowMs() - sampled >= 100) {  // moi 0.1s: trang thai cho HUD va nhat ky
            touch.send(10 + (phys[BTN_RIGHT] ? 1 : 0) + (touch.down ? 2 : 0), rx, ry);
            rx = ry = 0;
            sampled = nowMs();
        }
    }
    running = false;
    touch.release();
    touch.env = nullptr;
    ioctl(fd, EVIOCGRAB, 0);
    close(fd);
    ioctl(ui, UI_DEV_DESTROY);
    close(ui);
    vm->DetachCurrentThread();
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
    int ui = makeVirtual();
    if (ui < 0) {
        std::string err = strerror(errno);
        close(fd);
        return "UINPUT LOI: " + err;
    }
    for (int i = 0; i < 100 && held(fd, BTN_LEFT); i++) usleep(20000);
    usleep(500000);
    if (ioctl(fd, EVIOCGRAB, 1) != 0) {
        std::string err = strerror(errno);
        close(fd);
        close(ui);
        return "GRAB LOI: " + err;
    }
    running = true;
    worker = std::thread(forward, fd, ui);
    return "DANG BAT (" + path + "), giu chuot phai de xoay";
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_dung_mousebridge_Native_start(JNIEnv* env, jobject, jobject target) {
    stopBridge();
    env->GetJavaVM(&vm);
    if (injector) env->DeleteGlobalRef(injector);
    injector = env->NewGlobalRef(target);
    injectId = env->GetMethodID(env->GetObjectClass(target), "touch", "(III)V");
    return env->NewStringUTF(startBridge().c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_dung_mousebridge_Native_stop(JNIEnv*, jobject) {
    stopBridge();
}

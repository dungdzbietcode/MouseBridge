#include <jni.h>
#include <fcntl.h>
#include <poll.h>
#include <unistd.h>
#include <cerrno>
#include <cstring>
#include <ctime>
#include <string>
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
        if (has(key, BTN_RIGHT) && has(rel, REL_X)) {
            path = p;
            return fd;
        }
        close(fd);
    }
    return -1;
}

static std::string run(int seconds) {
    std::string path;
    int fd = findMouse(path);
    if (fd < 0) return "Khong tim thay chuot";
    if (ioctl(fd, EVIOCGRAB, 1) != 0) {
        std::string err = strerror(errno);
        close(fd);
        return "GRAB LOI: " + err + " (" + path + ")";
    }
    int rights = 0;
    time_t end = time(nullptr) + seconds;
    pollfd pf = {fd, POLLIN, 0};
    while (time(nullptr) < end) {
        if (poll(&pf, 1, 200) <= 0) continue;
        if (pf.revents & (POLLERR | POLLHUP)) break;
        input_event ev;
        while (read(fd, &ev, sizeof(ev)) == sizeof(ev)) {
            if (ev.type == EV_KEY && ev.code == BTN_RIGHT && ev.value == 1) rights++;
        }
    }
    ioctl(fd, EVIOCGRAB, 0);
    close(fd);
    return "GRAB OK " + path + ", nuot " + std::to_string(rights) + " lan chuot phai";
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_dung_mousebridge_MouseService_grab(JNIEnv* env, jobject, jint seconds) {
    return env->NewStringUTF(run(seconds).c_str());
}

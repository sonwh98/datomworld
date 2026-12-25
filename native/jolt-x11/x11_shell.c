#include <X11/Xlibint.h>
#include <X11/XKBlib.h>
#include <X11/keysym.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <errno.h>
#include <poll.h>
#include <pthread.h>
#include <stdatomic.h>
#include <unistd.h>

typedef struct {
    Display *display;
    Window window;
    Atom protocols, delete_window;
    int32_t width, height;
    uint8_t held[256];
    uint32_t buttons;
    uint16_t mods;
    unsigned alt[2], super[2], num_lock, caps_lock;
    atomic_int protocol_error;
    Bool disconnected, quit_sent;
    Bool detectable;
} X11Shell;

static uint64_t now_ns(void) {
    struct timespec now;
    clock_gettime(CLOCK_MONOTONIC, &now);
    return (uint64_t)now.tv_sec * 1000000000 + now.tv_nsec;
}

uint64_t dao_x11_ticks(void) { return now_ns() / 1000000; }

void dao_x11_delay(uint32_t ms) {
    struct timespec delay = {ms / 1000, (ms % 1000) * 1000000L};
    while (nanosleep(&delay, &delay) < 0 && errno == EINTR) {}
}

/* Xlib requires a process-wide protocol handler. Keep ownership on Display
 * and delegate errors for displays that belong to other clients. */
enum { SHELL_EXTENSION = -17492 };
static XErrorHandler previous_error;
static XIOErrorHandler previous_io_error;
static pthread_once_t error_handler_once = PTHREAD_ONCE_INIT;

static int protocol_error(Display *display, XErrorEvent *event) {
    XExtData *data = XFindOnExtensionList(&display->ext_data, SHELL_EXTENSION);
    if (!data) return previous_error ? previous_error(display, event) : _XDefaultError(display, event);
    X11Shell *s = (X11Shell *)data->private_data;
    atomic_store(&s->protocol_error, event->error_code);
    return 0;
}

static int io_error(Display *display) {
    if (XFindOnExtensionList(&display->ext_data, SHELL_EXTENSION)) return 0;
    return previous_io_error ? previous_io_error(display) : _XDefaultIOError(display);
}

static void install_error_handlers(void) {
    previous_error = XSetErrorHandler(protocol_error);
    previous_io_error = XSetIOErrorHandler(io_error);
}

static int release_extension(XExtData *data) { (void)data; return 0; }

static void io_exit(Display *display, void *context) {
    (void)display;
    (void)context;
    /* Returning from a fatal Xlib call would resume it with a broken
     * connection. Unwinding across a Vulkan call or Xlib locks is unsafe. */
    static const char message[] = "X11 connection lost inside Xlib\n";
    ssize_t written = write(STDERR_FILENO, message, sizeof(message) - 1);
    (void)written;
    _Exit(1);
}

static Bool dead(X11Shell *s) {
    if (!s->disconnected) {
        struct pollfd fd = {ConnectionNumber(s->display), 0, 0};
        if (poll(&fd, 1, 0) > 0 && (fd.revents & (POLLHUP | POLLERR | POLLNVAL)))
            s->disconnected = True;
    }
    return !s->window || s->disconnected || atomic_load(&s->protocol_error);
}

/* The owner must release all borrowed GPU surfaces before calling this. */
void dao_x11_destroy(X11Shell *s) {
    if (!dead(s)) XDestroyWindow(s->display, s->window);
    /* A disconnected Display may still contain broken Xlib internals.
     * Keep its callback data valid until process exit. */
    if (s->disconnected) return;
    XCloseDisplay(s->display);
    free(s);
}

X11Shell *dao_x11_open(const char *title, int32_t w, int32_t h) {
    /* The host must call open before any other Xlib or GPU initialization. */
    if (!XInitThreads()) return NULL;
    X11Shell *s = calloc(1, sizeof(*s));
    if (!s) return NULL;
    s->display = XOpenDisplay(NULL);
    if (!s->display) {
        free(s);
        return NULL;
    }
    XExtData *data = calloc(1, sizeof(*data));
    if (!data) {
        XCloseDisplay(s->display);
        free(s);
        return NULL;
    }
    atomic_init(&s->protocol_error, 0);
    data->number = SHELL_EXTENSION;
    data->private_data = (XPointer)s;
    data->free_private = release_extension;
    XAddToExtensionList(&s->display->ext_data, data);
    pthread_once(&error_handler_once, install_error_handlers);
    XSetIOErrorExitHandler(s->display, io_exit, s);
    s->width = w;
    s->height = h;
    s->window = XCreateSimpleWindow(s->display, RootWindow(s->display, 0),
                                    0, 0, w, h, 0, 0, 0);
    if (!s->window) {
        dao_x11_destroy(s);
        return NULL;
    }
    s->protocols = XInternAtom(s->display, "WM_PROTOCOLS", False);
    s->delete_window = XInternAtom(s->display, "WM_DELETE_WINDOW", False);
    if (!XSetWMProtocols(s->display, s->window, &s->delete_window, 1)) {
        dao_x11_destroy(s);
        return NULL;
    }
    XStoreName(s->display, s->window, title);
    XSelectInput(s->display, s->window, StructureNotifyMask | FocusChangeMask |
                 KeyPressMask | KeyReleaseMask | ButtonPressMask |
                 ButtonReleaseMask | PointerMotionMask);
    s->alt[0] = XkbKeysymToModifiers(s->display, XK_Alt_L);
    s->alt[1] = XkbKeysymToModifiers(s->display, XK_Alt_R) |
                XkbKeysymToModifiers(s->display, XK_ISO_Level3_Shift);
    s->super[0] = XkbKeysymToModifiers(s->display, XK_Super_L);
    s->super[1] = XkbKeysymToModifiers(s->display, XK_Super_R);
    s->num_lock = XkbKeysymToModifiers(s->display, XK_Num_Lock);
    s->caps_lock = XkbKeysymToModifiers(s->display, XK_Caps_Lock) | LockMask;
    XkbSetDetectableAutoRepeat(s->display, True, &s->detectable);
    XSync(s->display, False);
    if (dead(s)) {
        dao_x11_destroy(s);
        return NULL;
    }
    return s;
}

uint64_t dao_x11_window(X11Shell *s) { return s->window; }
uint64_t dao_x11_display(X11Shell *s) { return (uintptr_t)s->display; }

uint8_t dao_x11_show(X11Shell *s) {
    if (dead(s)) return 0;
    XMapWindow(s->display, s->window);
    XSync(s->display, False);
    return !dead(s);
}

uint8_t dao_x11_resize(X11Shell *s, int32_t w, int32_t h) {
    if (dead(s)) return 1; /* The next poll delivers the terminal event. */
    if (w < 1 || h < 1 || w > 65535 || h > 65535) return 0;
    XResizeWindow(s->display, s->window, w, h);
    XFlush(s->display);
    return 1;
}

static void put(uint8_t *out, uint64_t value, unsigned size) {
    for (unsigned i = 0; i < size; ++i) out[i] = value >> (8 * i);
}

uint8_t dao_x11_size(X11Shell *s, uint8_t *w, uint8_t *h) {
    put(w, s->width, 4);
    put(h, s->height, 4);
    return 1;
}

static void coordinate(uint8_t *out, float value) {
    uint32_t bits;
    memcpy(&bits, &value, sizeof(bits));
    put(out, bits, 4);
}

static uint32_t scancode(KeySym key) {
    if (key >= XK_a && key <= XK_z) return 4 + key - XK_a;
    if (key >= XK_A && key <= XK_Z) return 4 + key - XK_A;
    if (key >= XK_1 && key <= XK_9) return 30 + key - XK_1;
    switch (key) {
    case XK_0: return 39;
    case XK_Return: return 40;
    case XK_Escape: return 41;
    case XK_BackSpace: return 42;
    case XK_Tab: return 43;
    case XK_space: return 44;
    case XK_Right: return 79;
    case XK_Left: return 80;
    case XK_Down: return 81;
    case XK_Up: return 82;
    case XK_Control_L: return 224;
    case XK_Shift_L: return 225;
    case XK_Alt_L: return 226;
    case XK_Super_L: return 227;
    case XK_Control_R: return 228;
    case XK_Shift_R: return 229;
    case XK_ISO_Level3_Shift:
    case XK_Alt_R: return 230;
    case XK_Super_R: return 231;
    default: return 0;
    }
}

static const uint16_t modifier_bits[] = {0x40, 1, 0x100, 0x400, 0x80, 2, 0x200, 0x800};

static uint16_t modifier_pair(unsigned state, unsigned left, unsigned right,
                              uint16_t tracked, uint16_t left_bit) {
    uint16_t active = (state & left ? left_bit : 0) |
                      (state & right ? left_bit << 1 : 0);
    uint16_t known = active & tracked;
    if (known) return known;
    return active & left_bit ? left_bit : active;
}

static uint16_t pointer_mods(X11Shell *s, unsigned state) {
    return modifier_pair(state, ShiftMask, ShiftMask, s->mods, 1) |
           modifier_pair(state, ControlMask, ControlMask, s->mods, 0x40) |
           modifier_pair(state, s->alt[0], s->alt[1], s->mods, 0x100) |
           modifier_pair(state, s->super[0], s->super[1], s->mods, 0x400) |
           (state & s->num_lock ? 0x1000 : 0) |
           (state & s->caps_lock ? 0x2000 : 0);
}

static void resync_modifiers(X11Shell *s) {
    char keys[32] = {0};
    XQueryKeymap(s->display, keys);
    s->mods = 0;
    for (unsigned code = 8; code < 256; ++code) {
        if (!((unsigned char)keys[code / 8] & (1u << (code % 8)))) continue;
        uint32_t scan = scancode(XkbKeycodeToKeysym(s->display, code, 0, 0));
        if (scan >= 224 && scan <= 231) s->mods |= modifier_bits[scan - 224];
    }
}

static uint32_t keycode(KeySym key, uint32_t scan) {
    switch (key) {
    case XK_Return: return 13;
    case XK_Escape: return 27;
    case XK_BackSpace: return 8;
    case XK_Tab: return 9;
    default:
        if (key >= 32 && key <= 126) return key;
        return scan ? (1u << 30) | scan : 0;
    }
}

uint8_t dao_x11_poll(X11Shell *s, uint8_t *out) {
    while (!dead(s) && XPending(s->display) && !dead(s)) {
        XEvent x;
        XNextEvent(s->display, &x);
        if (x.xany.window != s->window) continue;
        uint32_t kind;
        memset(out, 0, 128);
        put(out + 8, now_ns(), 8);
        put(out + 16, s->window, 4);
        switch (x.type) {
        case KeyRelease:
            if (!s->detectable && XPending(s->display)) {
                XEvent next;
                XPeekEvent(s->display, &next);
                if (next.type == KeyPress && next.xkey.window == x.xkey.window &&
                    next.xkey.keycode == x.xkey.keycode && next.xkey.time == x.xkey.time)
                    continue;
            }
            /* fall through */
        case KeyPress: {
            unsigned code = x.xkey.keycode;
            if (code >= sizeof(s->held)) continue;
            uint32_t scan = scancode(XkbKeycodeToKeysym(s->display, code, 0, 0));
            KeySym logical = NoSymbol;
            unsigned consumed;
            XkbLookupKeySym(s->display, code, x.xkey.state, &consumed, &logical);
            uint8_t down = x.type == KeyPress;
            if (scan >= 224 && scan <= 231) {
                uint16_t mask = modifier_bits[scan - 224];
                if (down) s->mods |= mask;
                else s->mods &= ~mask;
            }
            kind = down ? 768 : 769;
            put(out + 24, scan, 4);
            put(out + 28, keycode(logical, scan), 4);
            put(out + 32, s->mods | (pointer_mods(s, x.xkey.state) & 0x3000), 2);
            out[36] = down;
            out[37] = down && s->held[code];
            s->held[code] = down;
            break;
        }
        case ButtonPress:
        case ButtonRelease: {
            unsigned button = x.xbutton.button;
            /* Wheel buttons have no snapshot consumer in this shell. */
            if (button == 8 || button == 9) button -= 4;
            else if (button < 1 || button > 3) continue;
            /* The implicit X11 button grab preserves releases outside. */
            uint32_t mask = 1u << (button - 1);
            uint8_t down = x.type == ButtonPress;
            if (down) s->buttons |= mask;
            else s->buttons &= ~mask;
            kind = down ? 1025 : 1026;
            put(out + 20, 1, 4);
            out[24] = button;
            out[25] = down;
            coordinate(out + 28, x.xbutton.x);
            coordinate(out + 32, x.xbutton.y);
            /* Private tail field. SDL's pointer coordinates occupy bytes 28–35. */
            put(out + 48, pointer_mods(s, x.xbutton.state), 2);
            break;
        }
        case MotionNotify:
            kind = 1024;
            put(out + 20, 1, 4);
            put(out + 24, s->buttons, 4);
            coordinate(out + 28, x.xmotion.x);
            coordinate(out + 32, x.xmotion.y);
            /* Private tail field. SDL's pointer coordinates occupy bytes 28–35. */
            put(out + 48, pointer_mods(s, x.xmotion.state), 2);
            break;
        case FocusIn:
        case FocusOut:
            if (x.xfocus.mode == NotifyGrab || x.xfocus.mode == NotifyUngrab) continue;
            kind = x.type == FocusIn ? 526 : 527;
            if (x.type == FocusOut) {
                memset(s->held, 0, sizeof(s->held));
                s->buttons = 0;
                s->mods = 0;
            } else {
                resync_modifiers(s);
            }
            break;
        case ConfigureNotify:
            if (s->width == x.xconfigure.width && s->height == x.xconfigure.height)
                continue;
            kind = 519;
            s->width = x.xconfigure.width;
            s->height = x.xconfigure.height;
            put(out + 20, s->width, 4);
            put(out + 24, s->height, 4);
            break;
        case ClientMessage:
            if (x.xclient.message_type != s->protocols || x.xclient.format != 32 ||
                (Atom)x.xclient.data.l[0] != s->delete_window) continue;
            kind = 528;
            break;
        case DestroyNotify:
            s->window = 0;
            goto terminal;
        default:
            continue;
        }
        put(out, kind, 4);
        return 1;
    }
terminal:
    if (dead(s) && !s->quit_sent) {
        s->quit_sent = True;
        memset(out, 0, 128);
        put(out, 256, 4);
        put(out + 8, now_ns(), 8);
        return 1;
    }
    return 0;
}

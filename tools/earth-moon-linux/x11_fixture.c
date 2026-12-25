/* Inject events through the server so the fixture exercises the native poll ABI. */
#include <X11/Xlib.h>
#include <X11/keysym.h>
#include <X11/extensions/XTest.h>
#include <stdint.h>
#include <sys/socket.h>

static void key(Display *d, Window w, KeySym sym, int type) {
    XEvent e = {0};
    e.xkey.type = type;
    e.xkey.window = w;
    e.xkey.keycode = XKeysymToKeycode(d, sym);
    XSendEvent(d, w, False, type == KeyPress ? KeyPressMask : KeyReleaseMask, &e);
}

static void pointer(Display *d, Window w, int type, int x, int y, unsigned state) {
    XEvent e = {0};
    if (type == MotionNotify) {
        e.xmotion.type = type;
        e.xmotion.window = w;
        e.xmotion.state = state;
        e.xmotion.x = x;
        e.xmotion.y = y;
        XSendEvent(d, w, False, PointerMotionMask, &e);
    } else {
        e.xbutton.type = type;
        e.xbutton.window = w;
        e.xbutton.button = 1;
        e.xbutton.state = state;
        e.xbutton.x = x;
        e.xbutton.y = y;
        XSendEvent(d, w, False, type == ButtonPress ? ButtonPressMask : ButtonReleaseMask, &e);
    }
}

void inject(uint64_t display, uint64_t window, int phase) {
    Display *d = (Display *)(uintptr_t)display;
    Window w = window;
    XEvent e = {0};
    switch (phase) {
    case 0:
        key(d, w, XK_Shift_L, KeyPress);
        key(d, w, XK_Shift_R, KeyPress);
        key(d, w, XK_Shift_L, KeyRelease);
        pointer(d, w, ButtonPress, 240, 300, ShiftMask);
        pointer(d, w, MotionNotify, 420, 310, ShiftMask);
        pointer(d, w, MotionNotify, 490, 320, ShiftMask);
        pointer(d, w, ButtonRelease, -20, 310, ShiftMask);
        key(d, w, XK_Shift_R, KeyRelease);
        key(d, w, XK_Left, KeyPress);
        key(d, w, XK_space, KeyPress);
        key(d, w, XK_space, KeyPress);
        break;
    case 1:
        pointer(d, w, ButtonPress, 240, 300, 0);
        key(d, w, XK_Shift_L, KeyPress);
        e.xfocus.type = FocusOut;
        e.xfocus.window = w;
        e.xfocus.mode = NotifyNormal;
        XSendEvent(d, w, False, FocusChangeMask, &e);
        pointer(d, w, MotionNotify, 450, 310, 0);
        e.xfocus.type = FocusIn;
        XSendEvent(d, w, False, FocusChangeMask, &e);
        key(d, w, XK_r, KeyPress);
        key(d, w, XK_Escape, KeyPress);
        break;
    case 2:
        e.xclient.type = ClientMessage;
        e.xclient.window = w;
        e.xclient.format = 32;
        e.xclient.message_type = XInternAtom(d, "WM_PROTOCOLS", False);
        e.xclient.data.l[0] = XInternAtom(d, "WM_DELETE_WINDOW", False);
        XSendEvent(d, w, False, NoEventMask, &e);
        break;
    case 3: {
        Window root = RootWindow(d, 0), child;
        int inside_x, inside_y, outside_x, outside_y;
        XTranslateCoordinates(d, w, root, 200, 220, &inside_x, &inside_y, &child);
        XTranslateCoordinates(d, w, root, 750, 220, &outside_x, &outside_y, &child);
        XTestFakeMotionEvent(d, 0, inside_x, inside_y, CurrentTime);
        XTestFakeButtonEvent(d, 1, True, CurrentTime);
        XTestFakeMotionEvent(d, 0, outside_x, outside_y, CurrentTime);
        XTestFakeButtonEvent(d, 1, False, CurrentTime);
        break;
    }
    case 4:
        XDestroyWindow(d, w);
        break;
    case 5:
        XTestFakeMotionEvent(d, 0, 1200, 740, CurrentTime);
        XSetInputFocus(d, RootWindow(d, 0), RevertToNone, CurrentTime);
        XTestFakeKeyEvent(d, XKeysymToKeycode(d, XK_Shift_R), True, CurrentTime);
        pointer(d, w, MotionNotify, 220, 220, ShiftMask | LockMask);
        XSetInputFocus(d, w, RevertToNone, CurrentTime);
        pointer(d, w, MotionNotify, 230, 220, ShiftMask | LockMask);
        break;
    case 6:
        XTestFakeKeyEvent(d, XKeysymToKeycode(d, XK_Shift_R), False, CurrentTime);
        XDestroyWindow(d, w);
        XResizeWindow(d, w, 320, 240); /* Force a protocol error on this display. */
        break;
    case 7:
        shutdown(ConnectionNumber(d), SHUT_RDWR);
        return;
    }
    XSync(d, False);
}

/*
 * Minimal zero-dependency Win32 window + input shell exporting the exact
 * SDL 3.4 ABI subset consumed by src/jolt/dao/sdl3/sdl3.jolt and
 * src/cljc/dao/sdl3/events.cljc (128-byte SDL_Event snapshots).
 *
 * Build on Windows x64 (MSVC):
 *   cl /nologo /O2 /LD win32_shell.c user32.lib kernel32.lib /Fe:jolt_win32.dll
 */
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#define EXPORT __declspec(dllexport)

/* SDL3 event type codes matching src/cljc/dao/sdl3/events.cljc */
#define SDL_EVENT_QUIT                      0x100u /* 256 */
#define SDL_EVENT_WINDOW_RESIZED            0x206u /* 518 */
#define SDL_EVENT_WINDOW_PIXEL_SIZE_CHANGED 0x207u /* 519 */
#define SDL_EVENT_WINDOW_FOCUS_GAINED       0x20Eu /* 526 */
#define SDL_EVENT_WINDOW_FOCUS_LOST         0x20Fu /* 527 */
#define SDL_EVENT_WINDOW_CLOSE_REQUESTED    0x210u /* 528 */
#define SDL_EVENT_KEY_DOWN                  0x300u /* 768 */
#define SDL_EVENT_KEY_UP                    0x301u /* 769 */
#define SDL_EVENT_MOUSE_MOTION              0x400u /* 1024 */
#define SDL_EVENT_MOUSE_BUTTON_DOWN         0x401u /* 1025 */
#define SDL_EVENT_MOUSE_BUTTON_UP           0x402u /* 1026 */

#define EVENT_QUEUE_CAP 256

typedef struct {
    HWND hwnd;
    HINSTANCE hinstance;
    uint32_t window_id;
} Win32Window;

static Win32Window *g_active_window = NULL;
static uint8_t g_queue[EVENT_QUEUE_CAP][128];
static uint32_t g_qhead = 0;
static uint32_t g_qtail = 0;
static uint32_t g_qcount = 0;
static int g_class_registered = 0;
static const char *g_last_error = "";
static LARGE_INTEGER g_qpc_freq;

static uint64_t now_ns(void) {
    LARGE_INTEGER c;
    if (g_qpc_freq.QuadPart == 0) {
        QueryPerformanceFrequency(&g_qpc_freq);
    }
    QueryPerformanceCounter(&c);
    if (g_qpc_freq.QuadPart == 0) {
        return (uint64_t)GetTickCount64() * 1000000ULL;
    }
    return (uint64_t)((c.QuadPart * 1000000000ULL) / (uint64_t)g_qpc_freq.QuadPart);
}

static void put_u32(uint8_t *b, size_t off, uint32_t v) { memcpy(b + off, &v, 4); }
static void put_i32(uint8_t *b, size_t off, int32_t v)  { memcpy(b + off, &v, 4); }
static void put_u16(uint8_t *b, size_t off, uint16_t v) { memcpy(b + off, &v, 2); }
static void put_u64(uint8_t *b, size_t off, uint64_t v) { memcpy(b + off, &v, 8); }
static void put_f32(uint8_t *b, size_t off, float v)    { memcpy(b + off, &v, 4); }

static void push_event(const uint8_t ev[128]) {
    if (g_qcount >= EVENT_QUEUE_CAP) {
        g_qhead = (g_qhead + 1) % EVENT_QUEUE_CAP;
        g_qcount--;
    }
    memcpy(g_queue[g_qtail], ev, 128);
    g_qtail = (g_qtail + 1) % EVENT_QUEUE_CAP;
    g_qcount++;
}

static uint16_t current_keymods(void) {
    uint16_t m = 0;
    if (GetKeyState(VK_LSHIFT) & 0x8000)   m |= 0x0001;
    if (GetKeyState(VK_RSHIFT) & 0x8000)   m |= 0x0002;
    if (GetKeyState(VK_LCONTROL) & 0x8000) m |= 0x0040;
    if (GetKeyState(VK_RCONTROL) & 0x8000) m |= 0x0080;
    if (GetKeyState(VK_LMENU) & 0x8000)    m |= 0x0100;
    if (GetKeyState(VK_RMENU) & 0x8000)    m |= 0x0200;
    if (GetKeyState(VK_LWIN) & 0x8000)     m |= 0x0400;
    if (GetKeyState(VK_RWIN) & 0x8000)     m |= 0x0800;
    return m;
}

static uint32_t vk_to_sdl_scancode(WPARAM vk) {
    if (vk >= 'A' && vk <= 'Z') return (uint32_t)(4 + (vk - 'A'));
    if (vk >= '1' && vk <= '9') return (uint32_t)(30 + (vk - '1'));
    switch (vk) {
        case '0':       return 39;
        case VK_RETURN: return 40;
        case VK_ESCAPE: return 41;
        case VK_BACK:   return 42;
        case VK_TAB:    return 43;
        case VK_SPACE:  return 44;
        case VK_RIGHT:  return 79;
        case VK_LEFT:   return 80;
        case VK_DOWN:   return 81;
        case VK_UP:     return 82;
        default:        return 0;
    }
}

static uint32_t vk_to_sdl_keycode(WPARAM vk) {
    if (vk >= 'A' && vk <= 'Z') return (uint32_t)('a' + (vk - 'A'));
    if (vk >= '0' && vk <= '9') return (uint32_t)vk;
    switch (vk) {
        case VK_RETURN: return 13;
        case VK_ESCAPE: return 27;
        case VK_BACK:   return 8;
        case VK_TAB:    return 9;
        case VK_SPACE:  return 32;
        default:        return (uint32_t)vk;
    }
}

static uint32_t wparam_mouse_mask(WPARAM wp) {
    uint32_t mask = 0;
    if (wp & MK_LBUTTON) mask |= 1u;
    if (wp & MK_MBUTTON) mask |= 2u;
    if (wp & MK_RBUTTON) mask |= 4u;
    return mask;
}

static LRESULT CALLBACK wnd_proc(HWND hwnd, UINT msg, WPARAM wp, LPARAM lp) {
    uint8_t ev[128];
    uint32_t wid = g_active_window ? g_active_window->window_id : 1u;

    switch (msg) {
        case WM_CLOSE:
            memset(ev, 0, sizeof(ev));
            put_u32(ev, 0, SDL_EVENT_WINDOW_CLOSE_REQUESTED);
            put_u64(ev, 8, now_ns());
            put_u32(ev, 16, wid);
            push_event(ev);
            return 0;

        case WM_DESTROY:
            memset(ev, 0, sizeof(ev));
            put_u32(ev, 0, SDL_EVENT_QUIT);
            put_u64(ev, 8, now_ns());
            push_event(ev);
            PostQuitMessage(0);
            return 0;

        case WM_SIZE: {
            int32_t w = (int32_t)(LOWORD(lp));
            int32_t h = (int32_t)(HIWORD(lp));
            if (w > 0 && h > 0) {
                memset(ev, 0, sizeof(ev));
                put_u32(ev, 0, SDL_EVENT_WINDOW_PIXEL_SIZE_CHANGED);
                put_u64(ev, 8, now_ns());
                put_u32(ev, 16, wid);
                put_i32(ev, 20, w);
                put_i32(ev, 24, h);
                push_event(ev);
            }
            return 0;
        }

        case WM_SETFOCUS:
            memset(ev, 0, sizeof(ev));
            put_u32(ev, 0, SDL_EVENT_WINDOW_FOCUS_GAINED);
            put_u64(ev, 8, now_ns());
            put_u32(ev, 16, wid);
            push_event(ev);
            return 0;

        case WM_KILLFOCUS:
            memset(ev, 0, sizeof(ev));
            put_u32(ev, 0, SDL_EVENT_WINDOW_FOCUS_LOST);
            put_u64(ev, 8, now_ns());
            put_u32(ev, 16, wid);
            push_event(ev);
            return 0;

        case WM_KEYDOWN:
        case WM_SYSKEYDOWN:
        case WM_KEYUP:
        case WM_SYSKEYUP: {
            int down = (msg == WM_KEYDOWN || msg == WM_SYSKEYDOWN);
            int rep = down && ((lp & (1L << 30)) != 0);
            memset(ev, 0, sizeof(ev));
            put_u32(ev, 0, down ? SDL_EVENT_KEY_DOWN : SDL_EVENT_KEY_UP);
            put_u64(ev, 8, now_ns());
            put_u32(ev, 16, wid);
            put_u32(ev, 24, vk_to_sdl_scancode(wp));
            put_u32(ev, 28, vk_to_sdl_keycode(wp));
            put_u16(ev, 32, current_keymods());
            ev[36] = (uint8_t)(down ? 1 : 0);
            ev[37] = (uint8_t)(rep ? 1 : 0);
            push_event(ev);
            return 0;
        }

        case WM_MOUSEMOVE: {
            float x = (float)(short)LOWORD(lp);
            float y = (float)(short)HIWORD(lp);
            memset(ev, 0, sizeof(ev));
            put_u32(ev, 0, SDL_EVENT_MOUSE_MOTION);
            put_u64(ev, 8, now_ns());
            put_u32(ev, 16, wid);
            put_u32(ev, 20, 1u);
            put_u32(ev, 24, wparam_mouse_mask(wp));
            put_f32(ev, 28, x);
            put_f32(ev, 32, y);
            push_event(ev);
            return 0;
        }

        case WM_LBUTTONDOWN:
        case WM_LBUTTONUP:
        case WM_MBUTTONDOWN:
        case WM_MBUTTONUP:
        case WM_RBUTTONDOWN:
        case WM_RBUTTONUP: {
            int down = (msg == WM_LBUTTONDOWN || msg == WM_MBUTTONDOWN || msg == WM_RBUTTONDOWN);
            uint8_t btn = (msg == WM_LBUTTONDOWN || msg == WM_LBUTTONUP) ? 1u
                        : (msg == WM_MBUTTONDOWN || msg == WM_MBUTTONUP) ? 2u : 3u;
            float x = (float)(short)LOWORD(lp);
            float y = (float)(short)HIWORD(lp);
            memset(ev, 0, sizeof(ev));
            put_u32(ev, 0, down ? SDL_EVENT_MOUSE_BUTTON_DOWN : SDL_EVENT_MOUSE_BUTTON_UP);
            put_u64(ev, 8, now_ns());
            put_u32(ev, 16, wid);
            put_u32(ev, 20, 1u);
            ev[24] = btn;
            ev[25] = (uint8_t)(down ? 1 : 0);
            put_f32(ev, 28, x);
            put_f32(ev, 32, y);
            push_event(ev);
            return 0;
        }

        default:
            return DefWindowProcW(hwnd, msg, wp, lp);
    }
}

EXPORT uint8_t SDL_Init(uint32_t flags) {
    (void)flags;
    QueryPerformanceFrequency(&g_qpc_freq);
    return 1;
}

EXPORT void *SDL_CreateWindow(const char *title, int32_t w, int32_t h, uint64_t flags) {
    HINSTANCE hinst = GetModuleHandleW(NULL);
    WCHAR wtitle[256];
    int n;
    RECT rc;
    DWORD style = WS_OVERLAPPEDWINDOW;
    HWND hwnd;
    Win32Window *win;

    (void)flags;
    if (!g_class_registered) {
        WNDCLASSEXW wc;
        memset(&wc, 0, sizeof(wc));
        wc.cbSize = sizeof(wc);
        wc.style = CS_HREDRAW | CS_VREDRAW;
        wc.lpfnWndProc = wnd_proc;
        wc.hInstance = hinst;
        wc.hCursor = LoadCursorW(NULL, MAKEINTRESOURCEW(32512));
        wc.lpszClassName = L"DaoPostgraphicsJoltWin32";
        if (!RegisterClassExW(&wc)) {
            g_last_error = "RegisterClassExW failed";
            return NULL;
        }
        g_class_registered = 1;
    }

    n = MultiByteToWideChar(CP_UTF8, 0, title ? title : "dao.postgraphics", -1, wtitle, 256);
    if (n <= 0) {
        wcscpy_s(wtitle, 256, L"dao.postgraphics");
    }

    rc.left = 0; rc.top = 0; rc.right = w; rc.bottom = h;
    AdjustWindowRect(&rc, style, FALSE);

    hwnd = CreateWindowExW(
        0,
        L"DaoPostgraphicsJoltWin32",
        wtitle,
        style,
        CW_USEDEFAULT, CW_USEDEFAULT,
        rc.right - rc.left, rc.bottom - rc.top,
        NULL, NULL, hinst, NULL
    );
    if (!hwnd) {
        g_last_error = "CreateWindowExW failed";
        return NULL;
    }

    win = (Win32Window *)calloc(1, sizeof(Win32Window));
    if (!win) {
        DestroyWindow(hwnd);
        g_last_error = "Out of memory";
        return NULL;
    }
    win->hwnd = hwnd;
    win->hinstance = hinst;
    win->window_id = 1u;
    g_active_window = win;
    return win;
}

EXPORT uint8_t SDL_ShowWindow(void *win) {
    Win32Window *w = (Win32Window *)win;
    if (!w || !w->hwnd) return 0;
    ShowWindow(w->hwnd, SW_SHOWNORMAL);
    BringWindowToTop(w->hwnd);
    SetForegroundWindow(w->hwnd);
    UpdateWindow(w->hwnd);
    return 1;
}

EXPORT uint8_t SDL_SetWindowSize(void *win, int32_t width, int32_t height) {
    Win32Window *w = (Win32Window *)win;
    RECT rc;
    if (!w || !w->hwnd) return 0;
    rc.left = 0; rc.top = 0; rc.right = width; rc.bottom = height;
    AdjustWindowRect(&rc, WS_OVERLAPPEDWINDOW, FALSE);
    return SetWindowPos(w->hwnd, NULL, 0, 0,
                        rc.right - rc.left, rc.bottom - rc.top,
                        SWP_NOMOVE | SWP_NOZORDER) ? 1 : 0;
}

EXPORT void SDL_DestroyWindow(void *win) {
    Win32Window *w = (Win32Window *)win;
    if (!w) return;
    if (w->hwnd) DestroyWindow(w->hwnd);
    if (g_active_window == w) g_active_window = NULL;
    free(w);
}

EXPORT void SDL_Quit(void) {
    g_qhead = g_qtail = g_qcount = 0;
}

EXPORT const char *SDL_GetError(void) {
    return g_last_error ? g_last_error : "";
}

EXPORT void SDL_Delay(uint32_t ms) {
    Sleep(ms);
}

EXPORT uint64_t SDL_GetTicks(void) {
    return (uint64_t)GetTickCount64();
}

EXPORT uint32_t SDL_GetWindowProperties(void *win) {
    return win ? 1u : 0u;
}

EXPORT uint64_t SDL_GetPointerProperty(uint32_t props, const char *name, uint64_t def) {
    (void)props;
    if (!g_active_window || !name) return def;
    if (strcmp(name, "SDL.window.win32.hwnd") == 0) {
        return (uint64_t)(uintptr_t)g_active_window->hwnd;
    }
    if (strcmp(name, "SDL.window.win32.hinstance") == 0) {
        return (uint64_t)(uintptr_t)g_active_window->hinstance;
    }
    return def;
}

EXPORT uint8_t SDL_GetWindowSizeInPixels(void *win, int32_t *out_w, int32_t *out_h) {
    Win32Window *w = (Win32Window *)win;
    RECT rc;
    if (!w || !w->hwnd || !GetClientRect(w->hwnd, &rc)) {
        g_last_error = "GetClientRect failed";
        return 0;
    }
    if (out_w) *out_w = (rc.right - rc.left) > 0 ? (rc.right - rc.left) : 1;
    if (out_h) *out_h = (rc.bottom - rc.top) > 0 ? (rc.bottom - rc.top) : 1;
    return 1;
}

EXPORT float SDL_GetWindowPixelDensity(void *win) {
    (void)win;
    return 1.0f;
}

EXPORT uint16_t SDL_GetModState(void) {
    return current_keymods();
}

EXPORT uint8_t SDL_PollEvent(uint8_t *out128) {
    MSG msg;
    while (PeekMessageW(&msg, NULL, 0, 0, PM_REMOVE)) {
        if (msg.message == WM_QUIT) {
            uint8_t ev[128];
            memset(ev, 0, sizeof(ev));
            put_u32(ev, 0, SDL_EVENT_QUIT);
            put_u64(ev, 8, now_ns());
            push_event(ev);
        } else {
            TranslateMessage(&msg);
            DispatchMessageW(&msg);
        }
    }
    if (g_qcount == 0) return 0;
    if (out128) memcpy(out128, g_queue[g_qhead], 128);
    g_qhead = (g_qhead + 1) % EVENT_QUEUE_CAP;
    g_qcount--;
    return 1;
}

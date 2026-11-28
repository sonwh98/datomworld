// SDL3's public property supplies NSWindow, while r4 SURF_WINDOW needs NSView.
// Called on the SDL/AppKit main thread; SDL owns the window, wgpu retains view.
#import <Cocoa/Cocoa.h>
#include <SDL3/SDL.h>
void *dao_sdl3_nsview(SDL_Window *window) {
    NSWindow *native = (__bridge NSWindow *)SDL_GetPointerProperty(
        SDL_GetWindowProperties(window), SDL_PROP_WINDOW_COCOA_WINDOW_POINTER, NULL);
    return native ? (__bridge void *)native.contentView : NULL;
}
// A command-line Chez process needs explicit AppKit activation to be visible.
void dao_sdl3_show(SDL_Window *window) {
    NSWindow *native = (__bridge NSWindow *)SDL_GetPointerProperty(
        SDL_GetWindowProperties(window), SDL_PROP_WINDOW_COCOA_WINDOW_POINTER, NULL);
    [NSApp setActivationPolicy:NSApplicationActivationPolicyRegular];
    [NSApp activateIgnoringOtherApps:YES];
    [native makeKeyAndOrderFront:nil];
}

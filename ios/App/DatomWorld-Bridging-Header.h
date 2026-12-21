// DatomWorld-Bridging-Header.h — the one header Swift sees of the native side.
// It is the host boundary (dao_ios.h): lifecycle, surface handoff, raw pointer
// facts, and the render loop entry. No renderer, camera or gesture API is
// exposed here because none exists on the Swift side of the boundary.
#import "dao_ios.h"

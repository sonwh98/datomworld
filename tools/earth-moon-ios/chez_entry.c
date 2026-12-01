#include <stdio.h>
#include <stdlib.h>
#include "scheme.h"
extern void register_ios_symbols(void);
int ios_chez_start(const char *script) {
    Sscheme_init(NULL);
    Sregister_boot_file("scheme.boot");
    Sregister_boot_file("petite.boot");
    Sbuild_heap("scheme", register_ios_symbols);
    const char *argv[] = {"DatomWorld", NULL};
    int result = Sscheme_script(script, 0, argv);
    Sscheme_deinit();
    return result;
}

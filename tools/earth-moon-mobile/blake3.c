// Only the Earth/Moon program digest. No EVP, signing or RNG entry points.
#include "blake3.h"

void earth_moon_blake3_v1(const void *input, size_t length, uint8_t *out) {
    blake3_hasher state;
    blake3_hasher_init(&state);
    blake3_hasher_update(&state, input, length);
    blake3_hasher_finalize(&state, out, BLAKE3_OUT_LEN);
}

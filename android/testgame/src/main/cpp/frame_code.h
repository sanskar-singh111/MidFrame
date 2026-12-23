// The frame number as a row of black and white blocks, drawn by the test game and read
// back by the live test. Positions are fractions of the picture, measured from the top left.
#pragma once
#include <cstdint>

namespace frame_code {

constexpr int kBlocks = 32;
constexpr float kLeft = 0.1f, kWidth = 0.8f, kTop = 0.93f, kHeight = 0.05f;

// 4 fixed bits, 20 bits of frame number, 8 check bits.
inline uint32_t encode(uint32_t frame) {
    frame &= 0xFFFFFu;
    const uint32_t check = (frame * 0x9E3779B1u) >> 24;
    return 0xA0000000u | frame << 8 | check;
}
// The frame number, or -1 if the blocks do not fit together.
inline int decode(uint32_t bits) {
    const uint32_t frame = bits >> 8 & 0xFFFFFu;
    return encode(frame) == bits ? int(frame) : -1;
}

}  // namespace frame_code

// Minimal Cortex-M0 vector table and reset handler for the smoke firmware.
#include <cstdint>

extern "C" {
extern std::uint32_t __stack_top;
[[noreturn]] void Reset_Handler() noexcept;
void app_main() noexcept;
}

using Handler = void (*)();

// Initial stack pointer, then the reset vector.
extern "C" __attribute__((section(".vectors"), used)) const Handler g_vectors[2]{
    reinterpret_cast<Handler>(&__stack_top),  // NOLINT: the ABI needs the SP here
    Reset_Handler,
};

extern "C" void Reset_Handler() noexcept
{
    app_main();
    for (;;) {
    }
}

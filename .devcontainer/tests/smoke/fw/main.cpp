#include <array>
#include <cstdint>

#include "add.hpp"

namespace {
volatile std::int32_t g_result{0};
}

extern "C" void app_main() noexcept
{
    constexpr std::array<std::int32_t, 3> values{1, 2, 3};
    g_result = smoke::sum(values);
}

#include "add.hpp"

#include <cstdint>
#include <span>

namespace smoke {

std::int32_t sum(std::span<const std::int32_t> values) noexcept
{
    std::int32_t total{0};
    for (const std::int32_t value : values) {
        total = add(total, value);
    }
    return total;
}

}  // namespace smoke

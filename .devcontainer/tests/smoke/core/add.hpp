#ifndef SMOKE_CORE_ADD_HPP
#define SMOKE_CORE_ADD_HPP

#include <cstdint>
#include <span>

namespace smoke {

[[nodiscard]] constexpr std::int32_t add(std::int32_t a, std::int32_t b) noexcept
{
    return a + b;
}

[[nodiscard]] std::int32_t sum(std::span<const std::int32_t> values) noexcept;

}  // namespace smoke

#endif  // SMOKE_CORE_ADD_HPP

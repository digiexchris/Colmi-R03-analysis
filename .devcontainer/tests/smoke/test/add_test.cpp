#include <array>
#include <cstdint>

#include <gtest/gtest.h>

#include "add.hpp"

TEST(SmokeAdd, AddsTwoNumbers)
{
    static_assert(smoke::add(2, 3) == 5);
    EXPECT_EQ(smoke::add(-4, 4), 0);
}

TEST(SmokeAdd, SumsASpan)
{
    constexpr std::array<std::int32_t, 4> values{1, 2, 3, 4};
    EXPECT_EQ(smoke::sum(values), 10);
}

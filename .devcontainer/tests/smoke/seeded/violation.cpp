// Deliberate coding-standard violations for the analyser self-tests.
// Every analyser must report at least one finding here. Do not fix.
#include <cstdint>

std::int32_t seeded_cstyle_cast(double value)
{
    return (std::int32_t)value;  // C-style cast
}

std::int32_t seeded_uninitialised()
{
    std::int32_t x;
    return x;  // read of an uninitialised variable
}

std::int32_t seeded_goto(std::int32_t n)
{
    if (n > 0) {
        goto done;  // goto
    }
    n = -n;
done:
    return n;
}

std::uint8_t seeded_narrowing(std::int32_t value)
{
    return value;  // implicit narrowing conversion
}

/*
 * feistel.cpp
 *
 * Stable Feistel-network obfuscation of int8 (int64).
 *
 * The 64-bit input is split into two 32-bit halves (L, R).
 * Eight rounds of the standard Feistel construction are applied:
 *
 *   new_L = R
 *   new_R = L ^ F(R, round_key[i])
 *
 * The round function F is a multiply-xorshift hash (Wang hash variant),
 * which provides good avalanche with no lookup tables or external deps.
 * Fixed round keys are derived from fractional bits of well-known constants.
 *
 * The mapping is a bijection on int64, so it is losslessly reversible,
 * and IMMUTABLE / PARALLEL SAFE — same input always produces same output.
 *
 * Versioning
 * ----------
 * Each implementation version is exported as a separate C symbol (feistel_1,
 * feistel_2, …) and registered as an IMMUTABLE SQL function of the same name.
 * A VOLATILE wrapper function feistel() dispatches based on the custom GUC
 * feistel.active_version, which is an in-process integer reloaded via SIGHUP.
 * This makes the per-call overhead a single integer comparison with no I/O.
 *
 * To cut over to a new version (requires superuser / deployment role):
 *
 *   ALTER SYSTEM SET feistel.active_version = 2;
 *   SELECT pg_reload_conf();
 *
 * All backends reload the GUC simultaneously on SIGHUP without disconnecting.
 *
 * The library must be in shared_preload_libraries so the GUC is defined at
 * startup before any ALTER SYSTEM or postgresql.conf reference to it:
 *
 *   shared_preload_libraries = 'feistel'   # in postgresql.conf
 *
 * Versions are monotonically numbered and never modified once deployed —
 * changes always introduce a new feistel_N, never alter an existing one.
 */

#include <climits>
#include <cstdint>

extern "C" {
#include "postgres.h"
#include "fmgr.h"
#include "utils/guc.h"

PG_MODULE_MAGIC;

void _PG_init(void);

PG_FUNCTION_INFO_V1(feistel_1);
PG_FUNCTION_INFO_V1(feistel);
}

// ---------------------------------------------------------------------------
// GUC — feistel.active_version
// ---------------------------------------------------------------------------

static int feistel_active_version = 1;

extern "C" void _PG_init(void) {
    DefineCustomIntVariable(
        "feistel.active_version",
        "Active Feistel obfuscation version. "
            "Change with ALTER SYSTEM SET feistel.active_version = N "
            "then SELECT pg_reload_conf().",
        NULL,
        &feistel_active_version,
        1,        // boot default
        1,        // min
        INT_MAX,  // max
        PGC_SIGHUP,
        0,
        NULL, NULL, NULL
    );
}

// ---------------------------------------------------------------------------
// Version 1 implementation
// ---------------------------------------------------------------------------

static constexpr int ROUNDS_V1 = 8;

// The salt (round keys) MUST be palindromic — K[i] == K[ROUNDS-1-i] —
// for the function to be involutory (feistel(feistel(x)) == x).
// Combined with the final L/R swap, the palindromic salt ensures the
// second application exactly reverses the first.
static constexpr uint32_t KEYS_V1[ROUNDS_V1] = {
    0x9e3779b9u,   // 2^32 / phi  (golden ratio)
    0x6c62272eu,   // FNV prime fragment
    0x85ebca6bu,   // MurmurHash3 mix constant
    0xc2b2ae35u,   // MurmurHash3 mix constant
    0xc2b2ae35u,   // mirror
    0x85ebca6bu,   // mirror
    0x6c62272eu,   // mirror
    0x9e3779b9u,   // mirror
};

// Wang hash — invertible, strong avalanche, branchless.
static uint32_t round_fn_v1(uint32_t x, uint32_t key) noexcept {
    x ^= key;
    x ^= x >> 16;
    x *= 0x45d9f3bu;
    x ^= x >> 16;
    return x;
}

static int64_t feistel_encrypt_v1(int64_t value) noexcept {
    const uint64_t u = static_cast<uint64_t>(value);
    uint32_t       L = static_cast<uint32_t>(u >> 32);
    uint32_t       R = static_cast<uint32_t>(u);

    for (int i = 0; i < ROUNDS_V1; ++i) {
        const uint32_t new_R = L ^ round_fn_v1(R, KEYS_V1[i]);
        L = R;
        R = new_R;
    }

    // Swap L and R on output — required for the involution property.
    return static_cast<int64_t>((static_cast<uint64_t>(R) << 32) | L);
}

// ---------------------------------------------------------------------------
// PostgreSQL entry points
// ---------------------------------------------------------------------------

extern "C" Datum feistel_1(PG_FUNCTION_ARGS) {
    PG_RETURN_INT64(feistel_encrypt_v1(PG_GETARG_INT64(0)));
}

// Wrapper — reads feistel_active_version (in-process GUC, no I/O) and
// dispatches to the appropriate versioned implementation.
// Add a WHEN clause here each time a new feistel_N is introduced.
extern "C" Datum feistel(PG_FUNCTION_ARGS) {
    switch (feistel_active_version) {
        case 1: PG_RETURN_INT64(feistel_encrypt_v1(PG_GETARG_INT64(0)));
        default:
            ereport(ERROR,
                (errcode(ERRCODE_INVALID_PARAMETER_VALUE),
                 errmsg("feistel: unknown active version %d",
                        feistel_active_version),
                 errhint("ALTER SYSTEM SET feistel.active_version to a valid version.")));
    }
    PG_RETURN_NULL(); // unreachable
}

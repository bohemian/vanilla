-- Feistel-network obfuscation of int8.
-- Requires feistel.so to be installed in $libdir via `make install`
-- from db/extensions/feistel/ before this migration runs.
--
-- feistel.active_version is a custom GUC defined in the .so, reloaded
-- across all backends simultaneously via:
--
--   ALTER SYSTEM SET feistel.active_version = N;
--   SELECT pg_reload_conf();
--
-- shared_preload_libraries must include 'feistel' in postgresql.conf.

-- Versioned implementations — IMMUTABLE, never modified once deployed.
-- Add feistel_2, feistel_3, … alongside new C symbols as versions are introduced.
CREATE FUNCTION feistel_1(bigint)
RETURNS bigint
AS '$libdir/feistel', 'feistel_1'
LANGUAGE C STRICT IMMUTABLE PARALLEL SAFE;

-- Wrapper — VOLATILE because the active version can change between transactions.
-- Dispatches via the in-process GUC feistel.active_version (no I/O, ~0.001 ms).
CREATE FUNCTION feistel(bigint)
RETURNS bigint
AS '$libdir/feistel', 'feistel'
LANGUAGE C STRICT VOLATILE PARALLEL UNSAFE;

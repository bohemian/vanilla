\echo Use "CREATE EXTENSION feistel" to load this file. \quit

-- Prerequisite: feistel must be in shared_preload_libraries so the GUC is
-- defined at startup. Add to postgresql.conf before CREATE EXTENSION:
--
--   shared_preload_libraries = 'feistel'
--
-- To cut over to a new version (deployment role / superuser):
--
--   ALTER SYSTEM SET feistel.active_version = 2;
--   SELECT pg_reload_conf();
--
-- All backends reload simultaneously via SIGHUP with no disconnection.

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

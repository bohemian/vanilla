# This Makefile exists because PGXS (PostgreSQL Extension Build System) requires the
# extension Makefile to live alongside the source files it compiles — PGXS sets up
# include paths, compiler flags, and install targets relative to its own location.
# From the project root, use `make feistel-extension` to compile the extension.

MODULE_big = feistel
OBJS       = feistel.o

EXTENSION  = feistel
DATA       = feistel--1.0.sql

PG_CONFIG  = pg_config
PGXS      := $(shell $(PG_CONFIG) --pgxs)
include $(PGXS)

# C++ compilation — CFLAGS + CPPFLAGS (the latter carries -I paths from PGXS)
# compiled with the C++ compiler.
PG_CXXFLAGS = $(CFLAGS) $(CPPFLAGS) -std=c++17 -fno-exceptions

feistel.o: feistel.cpp
	$(CXX) $(PG_CXXFLAGS) -c -o $@ $<

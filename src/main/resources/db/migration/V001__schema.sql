create table product (
    id          serial primary key,
    code        text,
    name        text,
    price_cents integer not null,
    -- No CHECK constraint: enum values managed in Java (ProductStatus) and may grow
    -- without a schema migration.
    status      text not null default 'ACTIVE'
);

create unique index product__code on product (code);

create table product_price_history (
    id          serial primary key,
    product_id  integer not null references product (id),
    started_at  timestamp(0) not null default now(),
    ended_at    timestamp(0) not null default timestamp '2111-11-11 11:11:11',
    price_cents integer not null
);

-- Covering index for the discounted-products query: product_id + window boundary + price.
create index product_price_history__product_id_ended_at_price_cents
    on product_price_history (product_id, ended_at, price_cents);

-- ---------------------------------------------------------------------------
-- Price-history trigger: journals price changes only (skips updates that do
-- not change price_cents).  started_at is 1 second after the previous period
-- closed so periods are contiguous with no overlap; falls back to now() for
-- the first period.
-- ---------------------------------------------------------------------------
create or replace function journal_product_price()
returns trigger as $$
declare
  _sentinel timestamp(0) := timestamp '2111-11-11 11:11:11';
  _prev_end timestamp(0);
begin
  if tg_op = 'UPDATE' and old.price_cents = new.price_cents then
    return new;
  end if;

  update product_price_history
     set ended_at = now()
   where product_id = new.id
     and ended_at = _sentinel;

  select max(ended_at) + interval '1 second'
    into _prev_end
    from product_price_history
   where product_id = new.id;

  insert into product_price_history (product_id, price_cents, started_at, ended_at)
  values (new.id, new.price_cents, coalesce(_prev_end, now()), _sentinel);

  return new;
end;
$$ language plpgsql;

create trigger product__update_insert__journal_product_price
after insert or update on product
for each row execute procedure journal_product_price();

-- ---------------------------------------------------------------------------
-- Product categories — self-referential tree with materialized hierarchy path.
-- Application code assumes the root category ("All") has id = 1 and is the
-- only row with a null parent_product_category_id.
-- ---------------------------------------------------------------------------
create table product_category (
    id                         serial primary key,
    name                       text not null,
    parent_product_category_id integer references product_category (id),
    -- CSV of category ids from root down to this category (e.g. "1,3,7").
    -- Managed by triggers below; never set by application code.
    hierarchy                  text not null default '',
    constraint product_category__name unique (name)
);

-- Supports fast prefix search: WHERE hierarchy LIKE '<prefix>,%'
create index product_category__hierarchy on product_category (hierarchy text_pattern_ops);

-- Many-to-many join table; composite PK prevents duplicate associations.
create table product_product_category (
    product_id          integer not null references product (id),
    product_category_id integer not null references product_category (id),
    primary key (product_id, product_category_id)
);

-- ---------------------------------------------------------------------------
-- Trigger 1: compute hierarchy for the row being inserted or reparented.
-- Skipped on cascade updates (parent unchanged) so the cascade's string
-- replacement is not overridden.
-- Raises an exception when a circular parent chain is detected.
-- ---------------------------------------------------------------------------
create or replace function compute_product_category_hierarchy()
returns trigger as $$
declare
    _ids  text[]  := array[new.id::text];
    _pid  integer := new.parent_product_category_id;
    _id   text;
    _ppid integer;
begin
    if tg_op = 'update'
       and old.parent_product_category_id is not distinct from new.parent_product_category_id
    then
        return new;  -- cascade update: keep value already set by cascade UPDATE
    end if;

    while _pid is not null loop
        if _pid::text = any(_ids) then
            raise exception
                'circular category hierarchy: id % appears more than once in the ancestor chain of category %',
                _pid, new.id;
        end if;

        select id::text, parent_product_category_id
          into _id, _ppid
          from product_category
         where id = _pid;

        _ids := array_prepend(_id, _ids);
        _pid := _ppid;
    end loop;

    new.hierarchy := array_to_string(_ids, ',');
    return new;
end;
$$ language plpgsql;

create trigger product_category__before_insert_update__hierarchy
before insert or update on product_category
for each row execute procedure compute_product_category_hierarchy();

-- ---------------------------------------------------------------------------
-- Trigger 2: when a category's hierarchy changes, cascade the new prefix to
-- all descendants via a single string-replacement UPDATE.
-- ---------------------------------------------------------------------------
create or replace function cascade_product_category_hierarchy()
returns trigger as $$
begin
    if old.hierarchy is distinct from new.hierarchy then
        update product_category
           set hierarchy = new.hierarchy
                        || substring(hierarchy from length(old.hierarchy) + 1)
         where hierarchy like old.hierarchy || ',%';
    end if;
    return null;
end;
$$ language plpgsql;

create trigger product_category__after_update__cascade_hierarchy
after update on product_category
for each row execute procedure cascade_product_category_hierarchy();

-- ---------------------------------------------------------------------------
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
-- ---------------------------------------------------------------------------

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

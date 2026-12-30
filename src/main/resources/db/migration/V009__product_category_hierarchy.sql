alter table product_category
    add column parent_product_category_id integer references product_category (id),
    add column hierarchy                   text not null default '';

-- Supports fast prefix search: WHERE hierarchy LIKE '<prefix>%'
create index product_category__hierarchy on product_category (hierarchy text_pattern_ops);

-- ---------------------------------------------------------------------------
-- Trigger 1: compute hierarchy for the row being inserted or reparented.
-- Skipped on cascade updates (parent unchanged) so the cascade's string
-- replacement is not overridden.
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
        return new;  -- cascade update: keep value set by cascade UPDATE
    end if;

    while _pid is not null loop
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
-- Restructure seed data.
-- Application code assumes the root category ("All") has id = 1.
-- V008 seeded "Other" first (id = 1); truncate and re-seed in correct order.
-- ---------------------------------------------------------------------------
truncate table product_product_category;
truncate table product_category restart identity;

insert into product_category (name) values ('All');           -- id=1, hierarchy → '1'
insert into product_category (name, parent_product_category_id)
    values ('Other', 1);                                      -- id=2, hierarchy → '1,2'

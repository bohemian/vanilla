-- Replace the hierarchy-computation trigger function with a version that
-- raises an exception when a circular parent chain is detected.
--
-- The check compares each ancestor id against the accumulated id list
-- (_ids) before appending it.  If the next ancestor is already present
-- we have visited it before → cycle.  This catches:
--   • direct self-reference  (new.parent_id = new.id)
--   • indirect cycle through the new row  (new.id → A → … → new.id)
--   • pre-existing cycle in stored data   (A → B → A)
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

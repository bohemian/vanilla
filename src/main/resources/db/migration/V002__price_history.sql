-- ---------------------------------------------------------------------------
-- Price-history journaling add-on.
--
-- Adds a product_price_history table that records every price the product has
-- ever had, with closed [started_at, ended_at) periods.  The sentinel value
-- '2111-11-11 11:11:11' marks the currently-open (latest) period.
--
-- The trigger on product maintains the table automatically:
--   • INSERT  → opens the first period.
--   • UPDATE (price changed) → closes the current period and opens a new one.
--   • UPDATE (price unchanged) → no-op; avoids spurious history rows.
--
-- started_at is set to max(ended_at) + 1 second of the previous periods so
-- that all periods are contiguous with no overlap.
-- ---------------------------------------------------------------------------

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

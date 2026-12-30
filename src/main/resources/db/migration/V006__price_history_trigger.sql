-- Price-history trigger:
--   1. Only journal when price_cents actually changes (ignore name, category updates).
--   2. started_at = greatest ended_at for the product + 1 second, so periods are
--      contiguous with no overlap. Falls back to now() for the first period.
--
-- Index supports both trigger lookups (product_id, ended_at = sentinel) and the
-- discounted-products query (product_id range scan on ended_at).
CREATE INDEX IF NOT EXISTS product_price_history__product_id_ended_at_price_cents
    ON product_price_history (product_id, ended_at, price_cents);

CREATE OR REPLACE FUNCTION journal_product_price()
RETURNS TRIGGER AS $$
DECLARE
  _sentinel TIMESTAMP(0) := TIMESTAMP '2111-11-11 11:11:11';
  _prev_end TIMESTAMP(0);
BEGIN
  IF TG_OP = 'UPDATE' AND OLD.price_cents = NEW.price_cents THEN
    RETURN NEW;
  END IF;

  -- Close the current open period.
  UPDATE product_price_history
     SET ended_at = NOW()
   WHERE product_id = NEW.id
     AND ended_at = _sentinel;

  -- started_at is 1 second after the previous period closed; NOW() for the first period.
  SELECT MAX(ended_at) + INTERVAL '1 second'
    INTO _prev_end
    FROM product_price_history
   WHERE product_id = NEW.id;

  INSERT INTO product_price_history (product_id, price_cents, started_at, ended_at)
  VALUES (NEW.id, NEW.price_cents, COALESCE(_prev_end, NOW()), _sentinel);

  RETURN NEW;
END;
$$ LANGUAGE plpgsql;

-- ---------------------------------------------------------------------------
-- Categories
-- Application code assumes the root ("All") has id = 1.
-- ---------------------------------------------------------------------------
insert into product_category (name) values ('All');                        -- id=1, hierarchy → '1'
insert into product_category (name, parent_product_category_id)
    values ('Other', 1);                                                   -- id=2, hierarchy → '1,2'

-- ---------------------------------------------------------------------------
-- Core products
-- ---------------------------------------------------------------------------
insert into product (code, name, price_cents) values
    ('W1',     'Widget 1',             123),
    ('W2',     'Widget 2',             234),
    ('W3',     'Widget 3',             345);

-- Sentinel product used exclusively by PricingHealthIndicator.
-- High price (999900 cents ≈ $9999) ensures it never appears in normal price-filtered queries.
insert into product (code, name, price_cents) values
    ('HEALTH', 'Health Check Sentinel', 999900);

-- ---------------------------------------------------------------------------
-- Example products demonstrating the discounted-products feature.
--
-- NEWPROD : no prior price change — only the trigger-created open row.
-- SALE1   : 20 % discount — peak 3 months ago, within the 6-month window.
-- SALE2   : 67 % discount — peak 5 months ago, within the 6-month window.
-- OLDDEAL : 75 % discount — peak 7 months ago, OUTSIDE the 6-month window.
--
-- For products with synthetic history, delete the trigger-created open row
-- and insert the desired closed periods plus a fresh open row manually.
-- ---------------------------------------------------------------------------

-- ── NEWPROD ───────────────────────────────────────────────────────────────────
-- Just insert; the trigger creates the single open row automatically.
INSERT INTO product (code, name, price_cents)
VALUES ('NEWPROD', 'New Product (no history)', 1000);

-- ── SALE1 ─────────────────────────────────────────────────────────────────────
INSERT INTO product (code, name, price_cents)
VALUES ('SALE1', 'Sale Item One (20% off)', 800);

DELETE FROM product_price_history
 WHERE product_id = (SELECT id FROM product WHERE code = 'SALE1');

-- Closed period: was 1000 cents, 4 → 3 months ago.
INSERT INTO product_price_history (product_id, price_cents, started_at, ended_at)
SELECT id, 1000,
       NOW() - INTERVAL '4 months',
       NOW() - INTERVAL '3 months'
  FROM product WHERE code = 'SALE1';

-- Current open row: 800 cents from 3 months ago to sentinel.
INSERT INTO product_price_history (product_id, price_cents, started_at, ended_at)
SELECT id, 800,
       NOW() - INTERVAL '3 months' + INTERVAL '1 second',
       TIMESTAMP '2111-11-11 11:11:11'
  FROM product WHERE code = 'SALE1';

-- ── SALE2 ─────────────────────────────────────────────────────────────────────
INSERT INTO product (code, name, price_cents)
VALUES ('SALE2', 'Sale Item Two (67% off)', 500);

DELETE FROM product_price_history
 WHERE product_id = (SELECT id FROM product WHERE code = 'SALE2');

-- Closed period: was 1500 cents, 6 months + 1 day → 5 months ago.
INSERT INTO product_price_history (product_id, price_cents, started_at, ended_at)
SELECT id, 1500,
       NOW() - INTERVAL '6 months' + INTERVAL '1 day',
       NOW() - INTERVAL '5 months'
  FROM product WHERE code = 'SALE2';

-- Current open row: 500 cents from 5 months ago to sentinel.
INSERT INTO product_price_history (product_id, price_cents, started_at, ended_at)
SELECT id, 500,
       NOW() - INTERVAL '5 months' + INTERVAL '1 second',
       TIMESTAMP '2111-11-11 11:11:11'
  FROM product WHERE code = 'SALE2';

-- ── OLDDEAL ───────────────────────────────────────────────────────────────────
INSERT INTO product (code, name, price_cents)
VALUES ('OLDDEAL', 'Old Deal (outside window)', 500);

DELETE FROM product_price_history
 WHERE product_id = (SELECT id FROM product WHERE code = 'OLDDEAL');

-- Closed period: was 2000 cents, 8 → 7 months ago (outside the 6-month window).
INSERT INTO product_price_history (product_id, price_cents, started_at, ended_at)
SELECT id, 2000,
       NOW() - INTERVAL '8 months',
       NOW() - INTERVAL '7 months'
  FROM product WHERE code = 'OLDDEAL';

-- Current open row: 500 cents from 7 months ago to sentinel.
INSERT INTO product_price_history (product_id, price_cents, started_at, ended_at)
SELECT id, 500,
       NOW() - INTERVAL '7 months' + INTERVAL '1 second',
       TIMESTAMP '2111-11-11 11:11:11'
  FROM product WHERE code = 'OLDDEAL';

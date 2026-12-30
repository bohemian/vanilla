-- No CHECK constraint: enum values are managed in Java (ProductStatus) and may grow
-- without a schema migration.
alter table product add column status text not null default 'ACTIVE';

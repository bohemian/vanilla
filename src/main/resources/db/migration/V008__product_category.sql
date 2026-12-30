create table product_category (
    id   serial primary key,
    name text   not null,
    constraint product_category__name unique (name)
);

-- Many-to-many join table; composite PK prevents duplicate associations.
create table product_product_category (
    product_id          integer not null references product (id),
    product_category_id integer not null references product_category (id),
    primary key (product_id, product_category_id)
);

-- Seed the catch-all category used when no specific category applies.
insert into product_category (name) values ('Other');

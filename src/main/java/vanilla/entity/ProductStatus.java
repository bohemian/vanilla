package vanilla.entity;

/**
 * Lifecycle state of a product. Stored as its name string; no DDL constraint so new values can be
 * added without a schema migration.
 */
public enum ProductStatus {
  ACTIVE,
  DELETED
}

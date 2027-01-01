package vanilla.lease;

/** Target methods used by {@link vanilla.lease.CacheLeaseAspectSpec}. */
public class CacheLeaseTarget {

  @CacheLease("widget")
  public void run(String id) {}

  @CacheLease(value = "widget", id = "#name")
  public void runNamed(String name) {}

  @CacheLease("widget")
  public void runAndThrow(String id) {
    throw new RuntimeException("boom");
  }
}

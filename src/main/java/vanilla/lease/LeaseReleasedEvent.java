package vanilla.lease;

import org.springframework.context.ApplicationEvent;

/** Published by {@link CacheLeaseAspect} immediately after a lease is released. */
public class LeaseReleasedEvent extends ApplicationEvent {

  private final String leaseName;

  public LeaseReleasedEvent(Object source, String leaseName) {
    super(source);
    this.leaseName = leaseName;
  }

  public String getLeaseName() {
    return leaseName;
  }
}

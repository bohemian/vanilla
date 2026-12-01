package vanilla.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.Map;

/** Live exchange rates returned by the Frankfurter API (api.frankfurter.app). */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ExchangeRates(String base, String date, Map<String, Double> rates) {}

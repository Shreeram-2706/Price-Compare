package com.pricecompare.pricecompare_backend.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Per-adapter enable/disable flags and discovery/scraping limits for Phase 2.
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "pricecompare.adapters")
public class VendorAdapterProperties {

    private boolean robotsCheckEnabled = true;
    private int requestTimeoutSeconds = 8;
    private int maxPagesPerSource = 2;
    private int maxListingsPerSource = 15;
    private boolean webDiscoveryEnabled = true;

    private AdapterToggle indiamart = new AdapterToggle(true);
    private AdapterToggle tradeindia = new AdapterToggle(true);
    private AdapterToggle exportersindia = new AdapterToggle(true);
    private AdapterToggle moglix = new AdapterToggle(true);
    private AdapterToggle industrybuying = new AdapterToggle(true);
    private AdapterToggle ltsufin = new AdapterToggle(true);

    private AdapterToggle amazon = new AdapterToggle(true);
    private AdapterToggle flipkart = new AdapterToggle(true);
    private AdapterToggle croma = new AdapterToggle(true);
    private AdapterToggle reliancedigital = new AdapterToggle(true);
    private AdapterToggle jiomart = new AdapterToggle(true);
    private AdapterToggle meesho = new AdapterToggle(true);
    private AdapterToggle snapdeal = new AdapterToggle(true);
    private AdapterToggle vijaysales = new AdapterToggle(true);

    @Getter
    @Setter
    public static class AdapterToggle {
        private boolean enabled;

        public AdapterToggle() {
            this.enabled = true;
        }

        public AdapterToggle(boolean enabled) {
            this.enabled = enabled;
        }
    }
}

package com.pricecompare.pricecompare_backend.service;

import com.pricecompare.pricecompare_backend.entity.Retailer;
import com.pricecompare.pricecompare_backend.enums.OfferAvailability;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderProduct;
import com.pricecompare.pricecompare_backend.repository.RetailerRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RetailerResolverServiceTest {

    @Mock
    private RetailerRepository retailerRepository;

    private RetailerResolverService resolverService;

    @BeforeEach
    void setUp() {
        resolverService = new RetailerResolverService(retailerRepository);
        lenient().when(retailerRepository.save(any(Retailer.class))).thenAnswer(invocation -> {
            Retailer r = invocation.getArgument(0);
            if (r.getId() == null) {
                r.setId(99L);
            }
            return r;
        });
    }

    @Test
    void resolvesKnownAliasVariantWithNullDomainToSeededRetailer() {
        Retailer jioMart = retailer(6L, "JioMart", "jiomart.com");
        when(retailerRepository.findByDomainIgnoreCase("jiomart.com"))
                .thenReturn(Optional.of(jioMart));

        ProviderProduct product = product(
                "JioMart Electronic",
                null,
                "https://www.google.com/shopping/product/123"
        );

        Retailer resolved = resolverService.resolve(product);

        assertNotNull(resolved);
        assertEquals(6L, resolved.getId());
        assertEquals("JioMart", resolved.getName());
        assertEquals("jiomart.com", resolved.getDomain());
        verify(retailerRepository, never()).save(any());
    }

    @Test
    void resolvesKnownRetailerSubdomainToCanonicalRetailer() {
        Retailer flipkart = retailer(2L, "Flipkart", "flipkart.com");
        when(retailerRepository.findByDomainIgnoreCase("flipkart.com"))
                .thenReturn(Optional.of(flipkart));

        ProviderProduct product = product(
                "Flipkart - SuperComNet",
                "dl.flipkart.com",
                "https://dl.flipkart.com/s/123"
        );

        Retailer resolved = resolverService.resolve(product);

        assertNotNull(resolved);
        assertEquals(2L, resolved.getId());
        assertEquals("flipkart.com", resolved.getDomain());
    }

    @Test
    void extractsDomainFromProductUrlWhenMerchantDomainIsNull() {
        when(retailerRepository.findByDomainIgnoreCase("poorvika.com"))
                .thenReturn(Optional.empty());
        when(retailerRepository.findByNameIgnoreCase("Poorvika Mobiles"))
                .thenReturn(Optional.empty());

        ProviderProduct product = product(
                "Poorvika Mobiles",
                null,
                "https://www.poorvika.com/vivo-t2x-5g"
        );

        Retailer resolved = resolverService.resolve(product);

        assertNotNull(resolved);
        assertEquals("Poorvika Mobiles", resolved.getName());
        assertEquals("poorvika.com", resolved.getDomain());
    }

    @Test
    void createsPlaceholderDomainForUnknownMerchantWithGoogleShoppingUrl() {
        when(retailerRepository.findByNameIgnoreCase("Vijay Sales"))
                .thenReturn(Optional.empty());
        when(retailerRepository.findByDomainIgnoreCase("merchant:vijay-sales"))
                .thenReturn(Optional.empty());

        ProviderProduct product = product(
                "Vijay Sales",
                "shopping.google.com",
                "https://www.google.co.in/shopping/product/456"
        );

        Retailer resolved = resolverService.resolve(product);

        assertNotNull(resolved);
        assertEquals("Vijay Sales", resolved.getName());
        assertEquals("merchant:vijay-sales", resolved.getDomain());
    }

    @Test
    void upgradesPlaceholderDomainWhenRealDomainArrivesLater() {
        Retailer existing = retailer(15L, "Vijay Sales", "merchant:vijay-sales");
        when(retailerRepository.findByDomainIgnoreCase("vijaysales.com"))
                .thenReturn(Optional.empty());
        when(retailerRepository.findByNameIgnoreCase("Vijay Sales"))
                .thenReturn(Optional.of(existing));
        when(retailerRepository.existsByDomainIgnoreCase("vijaysales.com"))
                .thenReturn(false);

        ProviderProduct product = product(
                "Vijay Sales",
                "vijaysales.com",
                "https://www.vijaysales.com/vivo-t2x"
        );

        Retailer resolved = resolverService.resolve(product);

        assertNotNull(resolved);
        assertEquals(15L, resolved.getId());
        assertEquals("vijaysales.com", resolved.getDomain());
    }

    @Test
    void returnsNullWhenMerchantNameIsMissing() {
        ProviderProduct product = product("   ", "amazon.in", "https://amazon.in/p/1");
        assertNull(resolverService.resolve(product));
    }

    private Retailer retailer(Long id, String name, String domain) {
        Retailer r = new Retailer();
        r.setId(id);
        r.setName(name);
        r.setDomain(domain);
        r.setActive(true);
        return r;
    }

    private ProviderProduct product(String merchantName, String merchantDomain, String productUrl) {
        return new ProviderProduct(
                "Vivo T2x 5G 128 GB",
                merchantName,
                merchantDomain,
                "prov-1",
                new BigDecimal("11999"),
                new BigDecimal("14999"),
                "INR",
                productUrl,
                "https://example.com/img.jpg",
                "Free delivery",
                "DISCOVERY",
                OfferAvailability.UNKNOWN
        );
    }
}

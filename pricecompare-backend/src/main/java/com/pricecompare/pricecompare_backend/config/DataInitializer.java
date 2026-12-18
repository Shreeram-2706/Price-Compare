package com.pricecompare.pricecompare_backend.config;

import com.pricecompare.pricecompare_backend.entity.Retailer;
import com.pricecompare.pricecompare_backend.repository.RetailerRepository;

import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@Configuration
public class DataInitializer {
    @Bean
    CommandLineRunner initializeRetailers(RetailerRepository retailerRepository) {
        return args -> {
            List<String[]> retailers = List.of(
                    new String[]{"Amazon India", "amazon.in"},
                    new String[]{"Flipkart", "flipkart.com"},
                    new String[]{"Meesho", "meesho.com"},
                    new String[]{"Snapdeal", "snapdeal.com"},
                    new String[]{"Tata CLiQ", "tatacliq.com"},
                    new String[]{"JioMart", "jiomart.com"},
                    new String[]{"Croma", "croma.com"},
                    new String[]{"Reliance Digital", "reliancedigital.in"},
                    new String[]{"Myntra", "myntra.com"},
                    new String[]{"Nykaa", "nykaa.com"},
                    new String[]{"IndiaMART", "indiamart.com"},
                    new String[]{"TradeIndia", "tradeindia.com"},
                    new String[]{"ExportersIndia", "exportersindia.com"},
                    new String[]{"Moglix", "moglix.com"},
                    new String[]{"Industrybuying", "industrybuying.com"},
                    new String[]{"L&T-SuFin", "lntsufin.com"},
                    new String[]{"Tolexo", "tolexo.com"},
                    new String[]{"SupplyVan", "supplyvan.com"},
                    new String[]{"ShakeDeal", "shakedeal.com"},
                    new String[]{"Udaan", "udaan.com"},
                    new String[]{"Power2SME", "power2sme.com"},
                    new String[]{"GeM Portal", "gem.gov.in"},
                    new String[]{"Vijay Sales", "vijaysales.com"},
                    new String[]{"BigBasket", "bigbasket.com"},
                    new String[]{"AJIO", "ajio.com"},
                    new String[]{"Swiggy Instamart", "swiggy.com"},
                    new String[]{"Blinkit", "blinkit.com"},
                    new String[]{"Zepto", "zeptonow.com"},
                    new String[]{"Apple India", "apple.com"}
            );

            for (String[] data : retailers) {
                String name = data[0];
                String domain = data[1];

                if (retailerRepository.findByDomainIgnoreCase(domain).isPresent()) {
                    continue;
                }

                retailerRepository.findByNameIgnoreCase(name).ifPresentOrElse(existing -> {
                    if (existing.getDomain() == null || existing.getDomain().startsWith("merchant:")) {
                        existing.setDomain(domain);
                        existing.setActive(true);
                        retailerRepository.save(existing);
                    }
                }, () -> {
                    Retailer retailer = new Retailer();
                    retailer.setName(name);
                    retailer.setDomain(domain);
                    retailer.setActive(true);
                    retailerRepository.save(retailer);
                    System.out.println("Retailer registered: " + name);
                });
            }

            System.out.println("Retailer initialization completed.");
        };
    }
}

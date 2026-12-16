package io.github.iy88.project1.api.seller;

import io.github.iy88.project1.product.application.ProductService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("infrastructure")
class SellerProductConfiguration {
    @Bean
    SellerProducts sellerProducts(ProductService productService) {
        return productService::publicProductsBySeller;
    }
}

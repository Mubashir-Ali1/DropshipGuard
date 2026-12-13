package org.example.repository;

import org.example.entity.AliExpressProduct;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * Cached AliExpress product readings, one per product, ship-to country and currency
 * (unique index product_id + country + currency, created by StockDataInitializer).
 */
@Repository
public interface AliExpressProductRepository extends MongoRepository<AliExpressProduct, String> {

    Optional<AliExpressProduct> findFirstByCountryAndCurrencyAndIdAliasesContaining(String country, String currency, String id);

    Optional<AliExpressProduct> findFirstByProductIdAndCountryAndCurrency(String productId, String country, String currency);
}

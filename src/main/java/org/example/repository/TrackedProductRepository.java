package org.example.repository;

import org.example.entity.TrackedProduct;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/** Products clients watch on the Price tracker. */
@Repository
public interface TrackedProductRepository extends MongoRepository<TrackedProduct, String> {

    List<TrackedProduct> findByClientIdOrderByCreatedAtDesc(String clientId);

    long countByClientId(String clientId);

    long countByClientIdAndAutoTrackTrue(String clientId);

    Optional<TrackedProduct> findFirstByClientIdAndCountryAndCurrencyAndIdAliasesContaining(String clientId, String country, String currency, String id);
}

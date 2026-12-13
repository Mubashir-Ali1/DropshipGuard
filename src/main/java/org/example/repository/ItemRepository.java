package org.example.repository;

import org.example.entity.Item;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ItemRepository extends MongoRepository<Item, String> {
    Optional<Item> findByClientIdAndItemNumber(String clientId, String itemNumber);
    boolean existsByClientIdAndItemNumber(String clientId, String itemNumber);
    List<Item> findByClientId(String clientId);
}

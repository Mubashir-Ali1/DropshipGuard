package org.example.repository;

import org.example.entity.ReorderSettings;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface ReorderSettingsRepository extends MongoRepository<ReorderSettings, String> {
    Optional<ReorderSettings> findByClientId(String clientId);
}

package org.example.repository;

import org.example.entity.ServiceToken;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface TokenRepository extends MongoRepository<ServiceToken, String> {
    Optional<ServiceToken> findFirstBy();
}

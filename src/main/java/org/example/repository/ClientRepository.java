package org.example.repository;

import org.example.entity.Client;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ClientRepository extends MongoRepository<Client, String> {
    Optional<Client> findByClientEmail(String clientEmail);
    boolean existsByClientEmail(String clientEmail);
    List<Client> findByUserId(String userId);
}

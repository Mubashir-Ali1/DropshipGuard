package org.example.repository;

import org.example.entity.OrderGoal;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface OrderGoalRepository extends MongoRepository<OrderGoal, String> {
    Optional<OrderGoal> findByClientId(String clientId);

    List<OrderGoal> findByClientIdIn(Collection<String> clientIds);

    void deleteByClientId(String clientId);
}

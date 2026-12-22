package com.campuscanteen.repository;

import java.util.List;

import org.springframework.data.mongodb.repository.MongoRepository;

import com.campuscanteen.model.PushSubscription;

public interface PushSubscriptionRepository extends MongoRepository<PushSubscription, String> {

    List<PushSubscription> findByUserIdOrderByCreatedAtDesc(String userId);

    boolean existsByEndpointAndUserId(String endpoint, String userId);

    void deleteByEndpoint(String endpoint);

    void deleteByEndpointAndUserId(String endpoint, String userId);
}

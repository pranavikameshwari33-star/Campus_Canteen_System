package com.campuscanteen.repository;

import java.util.Optional;

import org.springframework.data.mongodb.repository.MongoRepository;

import com.campuscanteen.model.Role;
import com.campuscanteen.model.User;

public interface UserRepository extends MongoRepository<User, String> {

    Optional<User> findByCollegeId(String collegeId);

    boolean existsByCollegeId(String collegeId);

    /** email must already be in lower case. */
    Optional<User> findByEmail(String email);

    Optional<User> findByGoogleSubject(String googleSubject);

    boolean existsByRole(Role role);

    /** False when the field is missing (accounts created before it existed). */
    boolean existsByIdAndMustChangePasswordTrue(String id);
}

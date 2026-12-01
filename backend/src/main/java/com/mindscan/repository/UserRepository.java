package com.mindscan.repository;

import com.mindscan.model.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByUsername(String username);
    Optional<User> findByEmail(String email);
    Optional<User> findByPublicId(String publicId);

    /** Case-insensitive uniqueness check for registration */
    boolean existsByUsernameIgnoreCase(String username);

    boolean existsByEmail(String email);
    boolean existsByUsername(String username);
}

package com.campuscanteen.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import com.campuscanteen.model.Role;
import com.campuscanteen.model.User;

/**
 * Takes administrator access away (deactivate) and gives it back (reactivate). Accounts are never deleted,
 * because orders, password resets and invitations refer to them.
 *
 * Rules: nobody can deactivate themselves, and at least one active administrator always remains.
 *
 * Why a lock: if ADMIN1 and ADMIN2 deactivate each other at the same moment, both could see "two active
 * administrators" and both could go ahead, leaving none. The local MongoDB has no transactions, so these changes
 * take turns: whoever creates the lock document first goes first, and the second one then sees the new situation.
 * The lock is in the database, not in Java, so it also works if two copies of the website are running.
 *
 * PasswordCheckInterceptor logs a deactivated administrator out at their next request.
 */
@Service
public class AdminAccessService {

    private static final Logger log = LoggerFactory.getLogger(AdminAccessService.class);

    private static final String LOCKS = "locks";
    private static final String LOCK_ID = "admin-access";
    /** A change takes milliseconds. If the website stops in the middle, the lock is ignored after this time. */
    private static final Duration LOCK_VALID_FOR = Duration.ofSeconds(30);
    private static final int LOCK_ATTEMPTS = 60;
    private static final long LOCK_PAUSE_MILLIS = 50;

    private final MongoTemplate mongo;
    private final AdminRegistrationService adminRegistrationService;
    private final Clock clock;

    public AdminAccessService(MongoTemplate mongo, AdminRegistrationService adminRegistrationService, Clock clock) {
        this.mongo = mongo;
        this.adminRegistrationService = adminRegistrationService;
        this.clock = clock;
    }

    /** Deactivates another administrator and cancels the unused invitation codes they created. */
    public User deactivate(String targetId, String actingAdminId) {
        if (targetId.equals(actingAdminId)) {
            throw new BusinessException("You cannot deactivate your own account. Ask another administrator to do it.");
        }
        String lock = lock();
        User target;
        try {
            target = findAdmin(targetId);
            if (!target.isActive()) {
                throw new BusinessException("Administrator " + target.getCollegeId() + " is already deactivated.");
            }
            Criteria otherActiveAdmins = activeAdmins().and("id").ne(targetId);
            if (!mongo.exists(new Query(otherActiveAdmins), User.class)) {
                throw new BusinessException("The last active administrator cannot be deactivated.");
            }
            User actingAdmin = requireActive(actingAdminId);
            mongo.updateFirst(byId(targetId), new Update()
                    .set("active", false)
                    .set("deactivatedBy", actingAdmin.getCollegeId())
                    .set("deactivatedAt", Instant.now(clock)), User.class);
            log.info("Administrator {} deactivated by {}.", target.getCollegeId(), actingAdmin.getCollegeId());
        } finally {
            unlock(lock);
        }
        // After the deactivation, so that a code created at the last moment is cancelled too (see createInvite).
        adminRegistrationService.cancelUnusedInvites(target.getCollegeId());
        return findAdmin(targetId);
    }

    /** Gives access back. The password stays as it was, and cancelled invitation codes stay cancelled. */
    public User reactivate(String targetId, String actingAdminId) {
        String lock = lock();
        try {
            User target = findAdmin(targetId);
            User actingAdmin = requireActive(actingAdminId);
            if (target.isActive()) {
                throw new BusinessException("Administrator " + target.getCollegeId() + " is already active.");
            }
            mongo.updateFirst(byId(targetId), new Update()
                    .set("active", true).unset("deactivatedBy").unset("deactivatedAt"), User.class);
            log.info("Administrator {} reactivated by {}.", target.getCollegeId(), actingAdmin.getCollegeId());
            return findAdmin(targetId);
        } finally {
            unlock(lock);
        }
    }

    private User findAdmin(String userId) {
        User user = mongo.findById(userId, User.class);
        if (user == null || user.getRole() != Role.CANTEEN_ADMIN) {
            throw new NotFoundException("Administrator not found");
        }
        return user;
    }

    /** The person clicking may have been deactivated a moment ago, while waiting for the lock. */
    private User requireActive(String adminId) {
        User admin = findAdmin(adminId);
        if (!admin.isActive()) {
            throw new BusinessException("Your own administrator account has been deactivated.");
        }
        return admin;
    }

    /** "Not false" instead of "true": an old account without the isActive field counts as active. */
    private static Criteria activeAdmins() {
        return Criteria.where("role").is(Role.CANTEEN_ADMIN).and("active").ne(false);
    }

    private static Query byId(String userId) {
        return new Query(Criteria.where("id").is(userId));
    }

    // ---------- Lock ----------

    /** Waits up to about 3 seconds for its turn and returns a key that only this caller knows. */
    private String lock() {
        String owner = UUID.randomUUID().toString();
        for (int attempt = 0; attempt < LOCK_ATTEMPTS; attempt++) {
            Instant now = Instant.now();
            // Takes over an expired lock or creates a new one. If somebody holds a valid lock, neither is
            // possible: inserting the same _id again fails with a duplicate key error.
            Query free = new Query(Criteria.where("_id").is(LOCK_ID).and("validUntil").lte(now));
            try {
                mongo.upsert(free, new Update().set("owner", owner).set("validUntil", now.plus(LOCK_VALID_FOR)), LOCKS);
                return owner;
            } catch (DuplicateKeyException e) {
                pause();
            }
        }
        throw new BusinessException("Another administrator account is being changed right now. Please try again.");
    }

    private void unlock(String owner) {
        mongo.remove(new Query(Criteria.where("_id").is(LOCK_ID).and("owner").is(owner)), LOCKS);
    }

    private static void pause() {
        try {
            Thread.sleep(LOCK_PAUSE_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException("The change was interrupted. Please try again.");
        }
    }
}

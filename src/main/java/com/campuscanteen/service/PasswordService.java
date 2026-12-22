package com.campuscanteen.service;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import com.campuscanteen.model.User;
import com.campuscanteen.repository.UserRepository;
import com.campuscanteen.web.form.ChangePasswordForm;

/**
 * Changing and resetting Campus Canteen passwords (Google passwords are never seen by this application).
 *
 * - change: the logged-in person sets a new password. They prove who they are with the current password, or
 *   by having signed in with Google in the last 10 minutes (that is also how a Google user who forgot the
 *   canteen password gets back in). An older Google login is not enough, for example on a phone left unlocked.
 * - resetByAdmin: an administrator, after checking the college ID card in person, creates a temporary
 *   password. It is shown once, only its BCrypt hash is stored, and it must be replaced at the next login.
 *
 * Plain passwords are never stored and never logged.
 */
@Service
public class PasswordService {

    public static final Duration GOOGLE_SIGN_IN_VALID_FOR = Duration.ofMinutes(10);

    static final int TEMPORARY_LENGTH = 12;
    /** Letters and digits without the ones that look alike: 0 O o, 1 l I i. */
    static final String TEMPORARY_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghjkmnpqrstuvwxyz23456789";
    /** BCrypt can only use the first 72 bytes (a letter such as é or a Telugu letter needs more than one byte). */
    private static final int BCRYPT_MAX_BYTES = 72;

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final MongoTemplate mongo;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public PasswordService(UserRepository userRepository, PasswordEncoder passwordEncoder, MongoTemplate mongo, Clock clock) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.mongo = mongo;
        this.clock = clock;
    }

    /** The account as it is in the database now (the login session only holds a copy from login time). */
    public User getAccount(String userId) {
        return userRepository.findById(userId).orElseThrow(() -> new NotFoundException("Account not found"));
    }

    /** True if the Google sign-in is at most 10 minutes old. Null means a login with a password. */
    public boolean isRecentGoogleSignIn(Instant googleSignInAt) {
        return googleSignInAt != null && !Instant.now(clock).isAfter(googleSignInAt.plus(GOOGLE_SIGN_IN_VALID_FOR));
    }

    /**
     * Sets a new password and returns the updated account. googleSignInAt: when this session signed in with
     * Google, or null for a password login. All other sessions are logged out (see PasswordCheckInterceptor).
     */
    public User change(String userId, ChangePasswordForm form, Instant googleSignInAt) {
        User user = getAccount(userId);
        String oldHash = user.getPasswordHash();
        if (!isRecentGoogleSignIn(googleSignInAt)) {
            if (oldHash == null) {
                throw new BusinessException("Sign in with Google again first, then set a password.");
            }
            String current = form.getCurrentPassword();
            if (googleSignInAt != null && (current == null || current.isEmpty())) {
                throw new BusinessException("Enter your current password, or sign in with Google again first.");
            }
            if (current == null || current.isEmpty() || !passwordEncoder.matches(current, oldHash)) {
                throw new BusinessException("The current password is not correct.");
            }
        }
        String newPassword = form.getNewPassword();
        if (!newPassword.equals(form.getConfirmPassword())) {
            throw new BusinessException("The two passwords do not match.");
        }
        if (newPassword.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
            throw new BusinessException("This password is too long. Use fewer characters or plain English letters.");
        }
        if (oldHash != null && passwordEncoder.matches(newPassword, oldHash)) {
            throw new BusinessException("The new password must be different from the current one.");
        }
        // Only if the password is still the one checked above (an administrator may have reset it meanwhile).
        Query unchanged = new Query(Criteria.where("id").is(userId).and("passwordHash").is(oldHash));
        Update update = new Update()
                .set("passwordHash", passwordEncoder.encode(newPassword))
                .set("passwordChangedAt", Instant.now(clock))
                .set("mustChangePassword", false);
        if (mongo.updateFirst(unchanged, update, User.class).getMatchedCount() == 0) {
            throw new BusinessException("The password was changed a moment ago. Please try again.");
        }
        return getAccount(userId);
    }

    /** Gives the account a temporary password. Administrators cannot do this to their own account. */
    public TemporaryPassword resetByAdmin(String userId, String adminUserId, String adminCollegeId) {
        if (userId.equals(adminUserId)) {
            throw new BusinessException("You cannot reset your own password here. Use Change password instead.");
        }
        User user = getAccount(userId);
        StringBuilder password = new StringBuilder();
        for (int i = 0; i < TEMPORARY_LENGTH; i++) {
            password.append(TEMPORARY_CHARS.charAt(random.nextInt(TEMPORARY_CHARS.length())));
        }
        Update update = new Update()
                .set("passwordHash", passwordEncoder.encode(password))
                .set("mustChangePassword", true)
                .set("passwordResetBy", adminCollegeId)
                .set("passwordResetAt", Instant.now(clock));
        mongo.updateFirst(new Query(Criteria.where("id").is(userId)), update, User.class);
        return new TemporaryPassword(user.getCollegeId(), user.getName(), password.toString());
    }

    /** Shown once to the administrator. toString hides the password, so it cannot end up in a log by accident. */
    public record TemporaryPassword(String collegeId, String name, String password) {
        @Override
        public String toString() {
            return "TemporaryPassword[" + collegeId + "]";
        }
    }
}

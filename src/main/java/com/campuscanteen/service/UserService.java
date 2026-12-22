package com.campuscanteen.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import com.campuscanteen.model.Role;
import com.campuscanteen.model.User;
import com.campuscanteen.repository.UserRepository;
import com.campuscanteen.security.PendingGoogleSignup;
import com.campuscanteen.web.form.CustomerDetailsForm;
import com.campuscanteen.web.form.GoogleRegistrationForm;
import com.campuscanteen.web.form.RegistrationForm;

/**
 * Creates user accounts. Passwords are hashed with BCrypt before saving.
 *
 * Note: the college ID is checked for format and uniqueness only. It is NOT verified
 * against an official college roster, because no roster is connected to this system.
 */
@Service
public class UserService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final MongoTemplate mongo;
    private final Clock clock;

    public UserService(UserRepository userRepository, PasswordEncoder passwordEncoder, MongoTemplate mongo, Clock clock) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.mongo = mongo;
        this.clock = clock;
    }

    /** College IDs are compared in upper case without surrounding spaces. */
    public static String normalizeCollegeId(String collegeId) {
        return collegeId == null ? "" : collegeId.trim().toUpperCase(Locale.ROOT);
    }

    /** Registers a student or faculty member. Administrator accounts cannot be created here. */
    public User registerCustomer(RegistrationForm form) {
        checkCustomerDetails(form);
        if (!form.getPassword().equals(form.getConfirmPassword())) {
            throw new BusinessException("The two passwords do not match.");
        }
        User user = newCustomer(form);
        user.setName(form.getName().trim());
        user.setPasswordHash(passwordEncoder.encode(form.getPassword()));
        return saveNewUser(user);
    }

    /**
     * Last step of "Sign in with Google": creates a student or faculty account for a verified college Google
     * account. Name and email come from Google; there is no password (the account logs in with Google only).
     */
    public User registerGoogleCustomer(GoogleRegistrationForm form, PendingGoogleSignup google) {
        checkCustomerDetails(form);
        checkGoogleAccountIsFree(google);
        User user = newCustomer(form);
        user.setName(google.name());
        user.setEmail(google.email());
        user.setGoogleSubject(google.subject());
        user.setPasswordHash(null);
        try {
            return saveNewUser(user);
        } catch (BusinessException e) {
            // The college ID was free a moment ago, so the clash may also be the Google email or ID.
            if (userRepository.existsByCollegeId(user.getCollegeId())) {
                throw e;
            }
            throw new BusinessException("This Google account is already linked to another canteen account.");
        }
    }

    /**
     * Links a verified college Google account to an EXISTING student/faculty account, but only if the correct
     * current password of that account is given. Never links by college ID or name alone.
     * Only email and googleSubject are added; the account's other details stay as they are.
     */
    public User linkGoogleAccount(String collegeId, String currentPassword, PendingGoogleSignup google) {
        User user = findByCollegeId(collegeId)
                .orElseThrow(() -> new BusinessException("No account with this college ID exists."));
        if (!user.getRole().isCustomer()) {
            throw new BusinessException("This college ID cannot be used with Google sign-in. "
                    + "Administrators log in on the administrator login page.");
        }
        if (currentPassword == null || currentPassword.isEmpty() || user.getPasswordHash() == null
                || !passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw new BusinessException("The password is not correct for this college ID.");
        }
        if (!user.isActive()) {
            throw new BusinessException("This account has been disabled by the canteen.");
        }
        if (user.getGoogleSubject() != null) {
            throw new BusinessException("This college ID is already linked to a Google account.");
        }
        checkGoogleAccountIsFree(google);
        // Only adds the two Google fields, and only if no Google account was linked in the meantime.
        Query notLinkedYet = new Query(Criteria.where("_id").is(user.getId()).and("googleSubject").exists(false));
        Update link = new Update().set("email", google.email()).set("googleSubject", google.subject());
        try {
            if (mongo.updateFirst(notLinkedYet, link, User.class).getModifiedCount() != 1) {
                throw new BusinessException("This college ID is already linked to a Google account.");
            }
        } catch (DuplicateKeyException e) {
            throw new BusinessException("This Google account is already linked to another canteen account.");
        }
        return userRepository.findById(user.getId()).orElseThrow();
    }

    private void checkGoogleAccountIsFree(PendingGoogleSignup google) {
        if (userRepository.findByGoogleSubject(google.subject()).isPresent()
                || userRepository.findByEmail(google.email()).isPresent()) {
            throw new BusinessException("This Google account is already linked to another canteen account.");
        }
    }

    /** Rules shared by both registration pages. */
    private static void checkCustomerDetails(CustomerDetailsForm form) {
        if (form.getRole() == null || !form.getRole().isCustomer()) {
            throw new BusinessException("Choose Student or Faculty.");
        }
        if (form.getRole() == Role.STUDENT && form.getYear() == null) {
            throw new BusinessException("Students must select their year of study.");
        }
    }

    private static User newCustomer(CustomerDetailsForm form) {
        User user = new User();
        user.setRole(form.getRole());
        user.setCollegeId(normalizeCollegeId(form.getCollegeId()));
        user.setDepartment(form.getDepartment().trim());
        user.setYear(form.getRole() == Role.STUDENT ? form.getYear() : null);
        user.setPhone(form.getPhone() == null || form.getPhone().isBlank() ? null : form.getPhone().trim());
        return user;
    }

    /** Creates a canteen administrator. Only called by the first-administrator setup. */
    public User createAdmin(String collegeId, String name, String rawPassword, String canteenId) {
        User user = new User();
        user.setRole(Role.CANTEEN_ADMIN);
        user.setCollegeId(normalizeCollegeId(collegeId));
        user.setName(name.trim());
        user.setDepartment("Canteen");
        user.setCanteenId(canteenId);
        user.setPasswordHash(passwordEncoder.encode(rawPassword));
        return saveNewUser(user);
    }

    private User saveNewUser(User user) {
        if (userRepository.existsByCollegeId(user.getCollegeId())) {
            throw new BusinessException("An account with this college ID already exists.");
        }
        user.setActive(true);
        user.setCreatedAt(Instant.now(clock));
        try {
            return userRepository.save(user);
        } catch (DuplicateKeyException e) {
            // Two registrations with the same ID at the same moment: the unique index stops the second one.
            throw new BusinessException("An account with this college ID already exists.");
        }
    }

    public Optional<User> findByCollegeId(String collegeId) {
        return userRepository.findByCollegeId(normalizeCollegeId(collegeId));
    }

    /**
     * Student and faculty accounts, newest first (at most 200). If a search text is given, only
     * accounts whose college ID starts with it are returned.
     */
    public List<User> listCustomers(String search) {
        Criteria criteria = Criteria.where("role").in(Role.STUDENT, Role.FACULTY);
        String prefix = normalizeCollegeId(search);
        if (!prefix.isEmpty()) {
            criteria = criteria.and("collegeId").regex("^" + Pattern.quote(prefix));
        }
        return mongo.find(new Query(criteria).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(200), User.class);
    }

    /**
     * Disables or re-enables a student or faculty account. A disabled account is logged out at
     * its next request (see PasswordCheckInterceptor) and cannot log in or place orders; its past orders are kept. Administrator accounts cannot be changed here
     * (see AdminAccessService).
     */
    public User setCustomerActive(String userId, boolean active) {
        User user = userRepository.findById(userId)
                .filter(u -> u.getRole().isCustomer())
                .orElseThrow(() -> new NotFoundException("Account not found"));
        user.setActive(active);
        return userRepository.save(user);
    }
}

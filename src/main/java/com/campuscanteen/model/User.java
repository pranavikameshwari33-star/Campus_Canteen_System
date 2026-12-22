package com.campuscanteen.model;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;

/**
 * One account in the "users" collection: a student, a faculty member or a canteen administrator.
 * collegeId is stored in upper case and is unique across all users (unique index).
 * email and googleSubject are set only for accounts that use "Sign in with Google"; both are unique
 * (sparse indexes, so accounts without them are not affected).
 */
@Document("users")
public class User {

    @Id
    private String id;
    private String name;
    private String collegeId;
    private Role role;
    private String department;
    /** Year of study. Only used for students. */
    private Integer year;
    private String phone;
    /** College Google email address in lower case. Only set for accounts linked to Google sign-in. */
    private String email;
    /** Google's permanent ID for the account (the "sub" value). Only set for accounts linked to Google sign-in. */
    private String googleSubject;
    /** BCrypt hash. The plain password is never stored. Empty (null) for Google-only accounts. */
    private String passwordHash;
    @Field("isActive")
    private boolean active = true;
    /** For canteen administrators: the canteen they manage. */
    private String canteenId;
    private Instant createdAt;
    /** When the person last changed the password, or it was set with tools/AdminPasswordReset (null if never). */
    private Instant passwordChangedAt;
    /** True after an administrator's reset: only the change-password page opens until a new one is set. */
    private boolean mustChangePassword;
    /** College ID of the administrator who last reset the password, and when (null if never). */
    private String passwordResetBy;
    private Instant passwordResetAt;
    /** Administrators only: college ID of the administrator who took the access away, and when (null while active). */
    private String deactivatedBy;
    private Instant deactivatedAt;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getCollegeId() { return collegeId; }
    public void setCollegeId(String collegeId) { this.collegeId = collegeId; }

    public Role getRole() { return role; }
    public void setRole(Role role) { this.role = role; }

    public String getDepartment() { return department; }
    public void setDepartment(String department) { this.department = department; }

    public Integer getYear() { return year; }
    public void setYear(Integer year) { this.year = year; }

    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }

    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }

    public String getGoogleSubject() { return googleSubject; }
    public void setGoogleSubject(String googleSubject) { this.googleSubject = googleSubject; }

    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }

    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }

    public String getCanteenId() { return canteenId; }
    public void setCanteenId(String canteenId) { this.canteenId = canteenId; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getPasswordChangedAt() { return passwordChangedAt; }
    public void setPasswordChangedAt(Instant passwordChangedAt) { this.passwordChangedAt = passwordChangedAt; }

    public boolean isMustChangePassword() { return mustChangePassword; }
    public void setMustChangePassword(boolean mustChangePassword) { this.mustChangePassword = mustChangePassword; }

    public String getPasswordResetBy() { return passwordResetBy; }
    public void setPasswordResetBy(String passwordResetBy) { this.passwordResetBy = passwordResetBy; }

    public Instant getPasswordResetAt() { return passwordResetAt; }
    public void setPasswordResetAt(Instant passwordResetAt) { this.passwordResetAt = passwordResetAt; }

    public String getDeactivatedBy() { return deactivatedBy; }
    public void setDeactivatedBy(String deactivatedBy) { this.deactivatedBy = deactivatedBy; }

    public Instant getDeactivatedAt() { return deactivatedAt; }
    public void setDeactivatedAt(Instant deactivatedAt) { this.deactivatedAt = deactivatedAt; }
}

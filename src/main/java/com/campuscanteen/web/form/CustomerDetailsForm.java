package com.campuscanteen.web.form;

import com.campuscanteen.model.Role;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * The student/faculty details asked by both registration pages: the normal one (RegistrationForm) and the
 * last step after "Sign in with Google" (GoogleRegistrationForm). Keeping them here means both pages use
 * exactly the same validation rules.
 */
public abstract class CustomerDetailsForm {

    @NotNull(message = "Choose Student or Faculty.")
    private Role role;

    @NotBlank(message = "Enter your roll number or faculty ID.")
    @Pattern(regexp = "^[A-Za-z0-9/-]{3,30}$",
            message = "College ID must be 3-30 characters: letters, digits, '-' or '/'.")
    private String collegeId;

    @NotBlank(message = "Enter your department.")
    @Size(max = 80, message = "Department is too long.")
    private String department;

    @Min(value = 1, message = "Year must be between 1 and 6.")
    @Max(value = 6, message = "Year must be between 1 and 6.")
    private Integer year;

    @Pattern(regexp = "^$|^[0-9]{10}$", message = "Phone number must be 10 digits.")
    private String phone;

    public Role getRole() { return role; }
    public void setRole(Role role) { this.role = role; }

    public String getCollegeId() { return collegeId; }
    /** Spaces around the ID (easy to paste by accident) are removed before validation. */
    public void setCollegeId(String collegeId) { this.collegeId = collegeId == null ? null : collegeId.trim(); }

    public String getDepartment() { return department; }
    public void setDepartment(String department) { this.department = department; }

    public Integer getYear() { return year; }
    public void setYear(Integer year) { this.year = year; }

    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }
}

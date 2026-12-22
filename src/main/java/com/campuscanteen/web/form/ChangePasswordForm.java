package com.campuscanteen.web.form;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * The change-password page. The new password follows the same rule as RegistrationForm.
 * currentPassword is checked by PasswordService, because it is not asked for after a Google login.
 */
public class ChangePasswordForm {

    private String currentPassword;

    @NotBlank(message = "Enter a new password.")
    @Size(min = 8, max = 64, message = "Password must be 8-64 characters.")
    private String newPassword;

    @NotBlank(message = "Confirm your new password.")
    private String confirmPassword;

    public String getCurrentPassword() { return currentPassword; }
    public void setCurrentPassword(String currentPassword) { this.currentPassword = currentPassword; }

    public String getNewPassword() { return newPassword; }
    public void setNewPassword(String newPassword) { this.newPassword = newPassword; }

    public String getConfirmPassword() { return confirmPassword; }
    public void setConfirmPassword(String confirmPassword) { this.confirmPassword = confirmPassword; }
}

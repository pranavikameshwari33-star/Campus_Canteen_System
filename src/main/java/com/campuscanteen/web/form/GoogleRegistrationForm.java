package com.campuscanteen.web.form;

import jakarta.validation.constraints.Size;

/**
 * The last registration step after "Sign in with Google" (/register/complete). Name and email come from the
 * verified Google account; there is no new password.
 *
 * currentPassword is only used when the college ID already has a (password) account: typing that account's
 * current password once links the Google account to it.
 */
public class GoogleRegistrationForm extends CustomerDetailsForm {

    @Size(max = 64, message = "Password is too long.")
    private String currentPassword;

    public String getCurrentPassword() { return currentPassword; }
    public void setCurrentPassword(String currentPassword) { this.currentPassword = currentPassword; }
}

package com.campuscanteen.web.form;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Data typed into the registration form. Validated on the server before anything is saved.
 * Role, college ID, department, year and phone (and their rules) are in CustomerDetailsForm.
 */
public class RegistrationForm extends CustomerDetailsForm {

    @NotBlank(message = "Enter your name.")
    @Size(max = 80, message = "Name is too long.")
    private String name;

    @NotBlank(message = "Enter a password.")
    @Size(min = 8, max = 64, message = "Password must be 8-64 characters.")
    private String password;

    @NotBlank(message = "Confirm your password.")
    private String confirmPassword;

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }

    public String getConfirmPassword() { return confirmPassword; }
    public void setConfirmPassword(String confirmPassword) { this.confirmPassword = confirmPassword; }
}

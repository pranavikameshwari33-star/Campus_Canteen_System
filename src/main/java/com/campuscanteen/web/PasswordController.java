package com.campuscanteen.web;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.campuscanteen.config.GoogleLoginProperties;
import com.campuscanteen.model.User;
import com.campuscanteen.security.CanteenOidcUser;
import com.campuscanteen.security.CanteenUserDetails;
import com.campuscanteen.service.BusinessException;
import com.campuscanteen.service.PasswordService;
import com.campuscanteen.web.form.ChangePasswordForm;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

/** "Change password" for every logged-in user, and the public "Forgot password?" help page (no emails are sent). */
@Controller
public class PasswordController {

    public static final String CHANGE_PASSWORD = "/account/password";

    private final PasswordService passwordService;
    private final GoogleLoginProperties google;

    public PasswordController(PasswordService passwordService, GoogleLoginProperties google) {
        this.passwordService = passwordService;
        this.google = google;
    }

    @GetMapping("/forgot-password")
    public String forgotPassword(Model model) {
        model.addAttribute("googleLoginEnabled", google.isEnabled());
        return "auth/forgot-password";
    }

    @GetMapping(CHANGE_PASSWORD)
    public String form(@AuthenticationPrincipal CanteenUserDetails user, Model model) {
        model.addAttribute("form", new ChangePasswordForm());
        return page(user, model);
    }

    @PostMapping(CHANGE_PASSWORD)
    public String change(@AuthenticationPrincipal CanteenUserDetails user,
                         @Valid @ModelAttribute("form") ChangePasswordForm form, BindingResult result,
                         Model model, RedirectAttributes redirect, HttpServletRequest request) {
        if (result.hasErrors()) {
            return page(user, model);
        }
        try {
            passwordService.change(user.getId(), form, isGoogleLogin(user));
        } catch (BusinessException e) {
            model.addAttribute("error", e.getMessage());
            return page(user, model);
        }
        request.changeSessionId();   // a session ID copied before the change stops working
        redirect.addFlashAttribute("success", "Password changed.");
        return "redirect:" + CHANGE_PASSWORD;
    }

    private String page(CanteenUserDetails user, Model model) {
        User account = passwordService.getAccount(user.getId());
        model.addAttribute("hasPassword", account.getPasswordHash() != null);
        model.addAttribute("mustChange", account.isMustChangePassword());
        model.addAttribute("googleLogin", isGoogleLogin(user));
        return "account/password";
    }

    /** True if this session was started with "Sign in with Google" (see CanteenOidcUser). */
    private static boolean isGoogleLogin(CanteenUserDetails user) {
        return user instanceof CanteenOidcUser;
    }
}

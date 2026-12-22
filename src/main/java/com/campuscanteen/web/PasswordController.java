package com.campuscanteen.web;

import java.time.Instant;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.campuscanteen.config.GoogleLoginConfig;
import com.campuscanteen.config.GoogleLoginProperties;
import com.campuscanteen.model.User;
import com.campuscanteen.security.CanteenOidcUser;
import com.campuscanteen.security.CanteenUserDetails;
import com.campuscanteen.service.BusinessException;
import com.campuscanteen.service.PasswordService;
import com.campuscanteen.web.form.ChangePasswordForm;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

/** "Change password" for every logged-in user, and the public "Forgot password?" help page (no emails are sent). */
@Controller
public class PasswordController {

    public static final String CHANGE_PASSWORD = "/account/password";

    private final PasswordService passwordService;
    private final GoogleLoginProperties google;
    private final SecurityContextRepository securityContextRepository = new HttpSessionSecurityContextRepository();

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
                         Model model, RedirectAttributes redirect, HttpServletRequest request,
                         HttpServletResponse response) {
        if (result.hasErrors()) {
            return page(user, model);
        }
        User account;
        try {
            account = passwordService.change(user.getId(), form, googleSignInAt(user));
        } catch (BusinessException e) {
            model.addAttribute("error", e.getMessage());
            return page(user, model);
        }
        request.changeSessionId();   // a session ID copied before the change stops working
        keepLoggedIn(user, account, request, response);
        redirect.addFlashAttribute("success", "Password changed.");
        return "redirect:" + CHANGE_PASSWORD;
    }

    private String page(CanteenUserDetails user, Model model) {
        User account = passwordService.getAccount(user.getId());
        model.addAttribute("hasPassword", account.getPasswordHash() != null);
        model.addAttribute("mustChange", account.isMustChangePassword());
        Instant googleSignInAt = googleSignInAt(user);
        model.addAttribute("recentGoogle", passwordService.isRecentGoogleSignIn(googleSignInAt));
        model.addAttribute("oldGoogle", googleSignInAt != null && !passwordService.isRecentGoogleSignIn(googleSignInAt));
        return "account/password";
    }

    /** When this session signed in with Google, or null if it logged in with a password. */
    private static Instant googleSignInAt(CanteenUserDetails user) {
        return user instanceof CanteenOidcUser google ? google.getSignedInAt() : null;
    }

    /**
     * Every session whose login is older than the new password is logged out (see PasswordCheckInterceptor).
     * This session made the change, so its login is replaced by one with the new password hash. The time of
     * the Google sign-in stays the same: changing the password does not extend the 10 minutes.
     */
    private void keepLoggedIn(CanteenUserDetails user, User account, HttpServletRequest request, HttpServletResponse response) {
        Authentication login;
        if (user instanceof CanteenOidcUser google) {
            CanteenOidcUser updated = new CanteenOidcUser(account, google.getIdToken(), google.getSignedInAt());
            login = new OAuth2AuthenticationToken(updated, updated.getAuthorities(), GoogleLoginConfig.REGISTRATION_ID);
        } else {
            CanteenUserDetails updated = new CanteenUserDetails(account);
            login = UsernamePasswordAuthenticationToken.authenticated(updated, null, updated.getAuthorities());
        }
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(login);
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, request, response);
    }
}

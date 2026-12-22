package com.campuscanteen.web;

import java.time.Clock;
import java.time.Instant;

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

import com.campuscanteen.config.GoogleLoginConfig;
import com.campuscanteen.model.Role;
import com.campuscanteen.model.User;
import com.campuscanteen.security.CanteenOidcUser;
import com.campuscanteen.security.CanteenUserDetails;
import com.campuscanteen.security.PendingGoogleSignup;
import com.campuscanteen.service.BusinessException;
import com.campuscanteen.service.UserService;
import com.campuscanteen.web.form.GoogleRegistrationForm;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;

/**
 * /register/complete: the last registration step after the first "Sign in with Google".
 *
 * Only reachable with a pending, verified Google sign-in in the session (see GoogleLoginFailureHandler);
 * otherwise it sends the visitor to the login page. On success the account is created (or, with the
 * correct current password, an existing account is linked) and the person is logged in.
 */
@Controller
public class GoogleRegistrationController {

    private static final String PAGE = "auth/register-complete";

    private final UserService userService;
    private final Clock clock;
    private final SecurityContextRepository securityContextRepository = new HttpSessionSecurityContextRepository();

    public GoogleRegistrationController(UserService userService, Clock clock) {
        this.userService = userService;
        this.clock = clock;
    }

    @GetMapping("/register/complete")
    public String form(@AuthenticationPrincipal CanteenUserDetails user, HttpSession session, Model model) {
        if (user != null) {
            return "redirect:/";
        }
        PendingGoogleSignup google = pendingSignup(session);
        if (google == null) {
            return "redirect:/login?google-failed";
        }
        GoogleRegistrationForm form = new GoogleRegistrationForm();
        form.setRole(Role.STUDENT);
        model.addAttribute("form", form);
        model.addAttribute("google", google);
        return PAGE;
    }

    @PostMapping("/register/complete")
    public String complete(@AuthenticationPrincipal CanteenUserDetails user,
                           @Valid @ModelAttribute("form") GoogleRegistrationForm form, BindingResult result,
                           Model model, HttpServletRequest request, HttpServletResponse response) {
        if (user != null) {
            return "redirect:/";
        }
        PendingGoogleSignup google = pendingSignup(request.getSession());
        if (google == null) {
            return "redirect:/login?google-failed";
        }
        model.addAttribute("google", google);
        boolean existingAccount = !result.hasFieldErrors("collegeId")
                && userService.findByCollegeId(form.getCollegeId()).isPresent();
        model.addAttribute("askPassword", existingAccount);
        if (existingAccount) {
            // Linking: only the college ID and the current password matter; the account keeps its own details.
            if (form.getCurrentPassword() == null || form.getCurrentPassword().isEmpty()) {
                model.addAttribute("notice", "An account with this college ID already exists. Enter its current "
                        + "password once to link your Google account to it.");
                return PAGE;
            }
            try {
                logIn(userService.linkGoogleAccount(form.getCollegeId(), form.getCurrentPassword(), google),
                        google, request, response);
            } catch (BusinessException e) {
                model.addAttribute("error", e.getMessage());
                return PAGE;
            }
            return "redirect:/home";
        }
        if (result.hasErrors()) {
            return PAGE;
        }
        try {
            logIn(userService.registerGoogleCustomer(form, google), google, request, response);
        } catch (BusinessException e) {
            model.addAttribute("error", e.getMessage());
            return PAGE;
        }
        return "redirect:/home";
    }

    /** The pending Google sign-in, or null if there is none or it is older than 15 minutes. */
    private PendingGoogleSignup pendingSignup(HttpSession session) {
        if (session == null || !(session.getAttribute(PendingGoogleSignup.SESSION_ATTRIBUTE) instanceof PendingGoogleSignup google)) {
            return null;
        }
        if (google.isExpired(Instant.now(clock))) {
            session.removeAttribute(PendingGoogleSignup.SESSION_ATTRIBUTE);
            return null;
        }
        return google;
    }

    /** Logs the person in exactly as a Google login would (same principal type, same ROLE_ authority). */
    private void logIn(User user, PendingGoogleSignup google, HttpServletRequest request, HttpServletResponse response) {
        request.getSession().removeAttribute(PendingGoogleSignup.SESSION_ATTRIBUTE);
        request.changeSessionId();   // new session ID at login (protects against session fixation)
        CanteenOidcUser principal = new CanteenOidcUser(user, google.idToken(), google.createdAt());
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new OAuth2AuthenticationToken(principal, principal.getAuthorities(),
                GoogleLoginConfig.REGISTRATION_ID));
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, request, response);
    }
}

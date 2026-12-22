package com.campuscanteen.web;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriComponentsBuilder;

import com.campuscanteen.model.User;
import com.campuscanteen.security.CanteenUserDetails;
import com.campuscanteen.service.AdminAccessService;
import com.campuscanteen.service.AdminRegistrationService;
import com.campuscanteen.service.BusinessException;
import com.campuscanteen.service.PasswordService;
import com.campuscanteen.service.UserService;

/**
 * Administrator page listing administrators (with invitation codes for new administrators) and
 * student and faculty accounts, where an account can be disabled
 * (for example if it was registered with someone else's roll number) or enabled again.
 * Also resets forgotten passwords (see PasswordService.resetByAdmin) and deactivates or reactivates other
 * administrators (see AdminAccessService).
 */
@Controller
@RequestMapping("/admin/accounts")
public class AdminAccountController {

    private final UserService userService;
    private final AdminRegistrationService adminRegistrationService;
    private final AdminAccessService adminAccessService;
    private final PasswordService passwordService;
    private final Clock clock;

    public AdminAccountController(UserService userService, AdminRegistrationService adminRegistrationService,
                                  AdminAccessService adminAccessService, PasswordService passwordService, Clock clock) {
        this.adminAccessService = adminAccessService;
        this.passwordService = passwordService;
        this.clock = clock;
        this.userService = userService;
        this.adminRegistrationService = adminRegistrationService;
    }

    @GetMapping
    public String accounts(@RequestParam(required = false) String q, Model model) {
        model.addAttribute("q", q == null ? "" : q.trim());
        model.addAttribute("accounts", userService.listCustomers(q));
        model.addAttribute("admins", adminRegistrationService.listAdmins());
        model.addAttribute("invites", adminRegistrationService.listInvites());
        model.addAttribute("now", Instant.now(clock));
        return "admin/accounts";
    }

    @PostMapping("/{id}/active")
    public String setActive(@PathVariable String id, @RequestParam boolean active,
                            @RequestParam(required = false) String q, RedirectAttributes redirect) {
        User user = userService.setCustomerActive(id, active);
        redirect.addFlashAttribute("success", "Account " + user.getCollegeId()
                + (active ? " enabled. The person can log in again." : " disabled. The person is logged out and can no longer log in or order."));
        return backToAccounts(q);
    }

    /** Takes administrator access away from another administrator. The safety rules are in AdminAccessService. */
    @PostMapping("/{id}/deactivate-admin")
    public String deactivateAdmin(@AuthenticationPrincipal CanteenUserDetails admin, @PathVariable String id,
                                  RedirectAttributes redirect) {
        try {
            User user = adminAccessService.deactivate(id, admin.getId());
            redirect.addFlashAttribute("success", "Administrator " + user.getCollegeId() + " deactivated. They are logged "
                    + "out and can no longer log in. Their unused invitation codes were cancelled.");
        } catch (BusinessException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return backToAccounts(null);
    }

    @PostMapping("/{id}/reactivate-admin")
    public String reactivateAdmin(@AuthenticationPrincipal CanteenUserDetails admin, @PathVariable String id,
                                  RedirectAttributes redirect) {
        try {
            User user = adminAccessService.reactivate(id, admin.getId());
            redirect.addFlashAttribute("success", "Administrator " + user.getCollegeId()
                    + " reactivated. They can log in again with their old password.");
        } catch (BusinessException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return backToAccounts(null);
    }

    /**
     * Creates a temporary password for a student, faculty member or ANOTHER administrator, after the person
     * has shown their college ID card. It is passed to the next page once and never stored in plain text.
     */
    @PostMapping("/{id}/reset-password")
    public String resetPassword(@AuthenticationPrincipal CanteenUserDetails admin, @PathVariable String id,
                                @RequestParam(required = false) String q, RedirectAttributes redirect) {
        try {
            redirect.addFlashAttribute("temporaryPassword",
                    passwordService.resetByAdmin(id, admin.getId(), admin.getCollegeId()));
        } catch (BusinessException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return backToAccounts(q);
    }

    private static String backToAccounts(String q) {
        return "redirect:" + UriComponentsBuilder.fromPath("/admin/accounts")
                .queryParamIfPresent("q", Optional.ofNullable(q).filter(s -> !s.isBlank()))
                .encode().toUriString();
    }
}

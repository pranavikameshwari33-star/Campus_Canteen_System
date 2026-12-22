package com.campuscanteen.web;

import java.util.Objects;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import com.campuscanteen.model.User;
import com.campuscanteen.repository.UserRepository;
import com.campuscanteen.security.CanteenUserDetails;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Three checks before every page of a logged-in person (see WebConfig for the few exceptions):
 *
 * 1. The account was disabled (student, faculty) or deactivated (administrator): the session is logged out,
 *    so the access ends at once and not only at the next login.
 * 2. The password was changed or reset after this session logged in: the session is logged out. A login
 *    carries the password hash it started with, so a different hash in the database means "older login".
 *    PasswordController gives the session that made the change the new hash, so that one stays logged in.
 * 3. An administrator reset the password: only /account/password opens (and logging out works) until the
 *    person has chosen their own password.
 *
 * They ask the database each time, so they take effect at once in every open session.
 */
@Component
public class PasswordCheckInterceptor implements HandlerInterceptor {

    private final UserRepository userRepository;

    public PasswordCheckInterceptor(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        Authentication login = SecurityContextHolder.getContext().getAuthentication();
        if (login == null || !(login.getPrincipal() instanceof CanteenUserDetails user)) {
            return true;
        }
        User account = userRepository.findById(user.getId()).orElse(null);
        if (account == null) {
            return true;
        }
        if (!account.isActive()) {
            new SecurityContextLogoutHandler().logout(request, response, login);
            response.sendRedirect(request.getContextPath()
                    + (user.isAdmin() ? "/admin/login?deactivated" : "/login?disabled"));
            return false;
        }
        if (!Objects.equals(user.getPassword(), account.getPasswordHash())) {
            new SecurityContextLogoutHandler().logout(request, response, login);
            response.sendRedirect(request.getContextPath() + "/login?password-changed");
            return false;
        }
        String changePage = request.getContextPath() + PasswordController.CHANGE_PASSWORD;
        if (account.isMustChangePassword() && !request.getRequestURI().equals(changePage)) {
            response.sendRedirect(changePage);
            return false;
        }
        return true;
    }
}

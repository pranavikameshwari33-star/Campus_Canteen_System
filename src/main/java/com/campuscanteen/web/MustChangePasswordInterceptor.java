package com.campuscanteen.web;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import com.campuscanteen.repository.UserRepository;
import com.campuscanteen.security.CanteenUserDetails;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * After an administrator has reset a password, the person can only open /account/password (and log out)
 * until they have chosen their own password.
 *
 * Runs before every page (see WebConfig for the few exceptions). It asks the database each time, not the
 * login session, so a reset also takes effect for people who are logged in at that moment.
 */
@Component
public class MustChangePasswordInterceptor implements HandlerInterceptor {

    private final UserRepository userRepository;

    public MustChangePasswordInterceptor(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        Authentication login = SecurityContextHolder.getContext().getAuthentication();
        if (login == null || !(login.getPrincipal() instanceof CanteenUserDetails user)
                || !userRepository.existsByIdAndMustChangePasswordTrue(user.getId())) {
            return true;
        }
        response.sendRedirect(request.getContextPath() + PasswordController.CHANGE_PASSWORD);
        return false;
    }
}

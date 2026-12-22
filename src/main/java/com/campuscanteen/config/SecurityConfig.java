package com.campuscanteen.config;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;

import com.campuscanteen.security.CanteenUserDetails;
import com.campuscanteen.security.CollegeOidcUserService;
import com.campuscanteen.security.GoogleLoginFailureHandler;

/**
 * Who may open which page. Every rule is checked on the server, so hiding a link is never
 * the only protection.
 *
 * - Public: welcome page, login, registration (customer and administrator), CSS/JS, the bundled food photos and the
 *   files that let a phone install the site and receive notifications (/manifest.webmanifest, /sw.js, /offline.html).
 *   /admin/register itself only creates an administrator for the very first setup or with a
 *   valid invitation code (see AdminRegistrationService).
 * - /admin/**: canteen administrators only.
 * - /account/password: everyone who is logged in. /forgot-password is a public help page.
 * - Ordering pages and /push/** (switching notifications on or off): students and faculty only (same rules for both).
 * - Students and faculty can also "Sign in with Google" with a college account (only when GOOGLE_CLIENT_ID
 *   is set). Administrators always use the college-ID + password login.
 * CSRF protection is on (Thymeleaf adds the hidden token to every form automatically).
 */
@Configuration
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, GoogleLoginProperties google,
                                                   ObjectProvider<ClientRegistrationRepository> googleRegistration,
                                                   CollegeOidcUserService collegeOidcUserService,
                                                   GoogleLoginFailureHandler googleLoginFailureHandler) throws Exception {
        http
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/", "/login", "/admin/login", "/admin/register", "/register",
                        "/forgot-password", "/css/**", "/js/**", "/images/**", "/error",
                        "/sw.js", "/manifest.webmanifest", "/offline.html", "/privacy", "/terms").permitAll()
                // Google sign-in: start (/oauth2/authorization/google), Google's answer (/login/oauth2/code/google)
                // and the last registration step. /register/complete itself requires a pending Google sign-in.
                .requestMatchers("/oauth2/**", "/login/oauth2/**", "/register/complete").permitAll()
                .requestMatchers("/admin/**").hasRole("CANTEEN_ADMIN")
                .requestMatchers("/home", "/menu/**", "/cart/**", "/checkout/**", "/orders/**", "/push/**")
                    .hasAnyRole("STUDENT", "FACULTY")
                .anyRequest().authenticated())
            .formLogin(form -> form
                .loginPage("/login")
                .loginProcessingUrl("/login")
                .usernameParameter("collegeId")
                .passwordParameter("password")
                .successHandler(roleBasedSuccessHandler())
                .failureHandler(loginFailureHandler())
                .permitAll())
            .logout(logout -> logout
                .logoutUrl("/logout")
                .logoutSuccessUrl("/login?logout")
                .permitAll());

        // "Sign in with Google", only when GOOGLE_CLIENT_ID is set (see GoogleLoginConfig).
        ClientRegistrationRepository registrations = googleRegistration.getIfAvailable();
        if (registrations != null) {
            http.oauth2Login(oauth -> oauth
                .loginPage("/login")
                .clientRegistrationRepository(registrations)
                // Google's access token is not needed later; keep it only in the session, never in a shared store.
                .authorizedClientRepository(new HttpSessionOAuth2AuthorizedClientRepository())
                .authorizationEndpoint(endpoint -> endpoint
                    .authorizationRequestResolver(googleRequestResolver(registrations, google.allowedDomain())))
                .userInfoEndpoint(userInfo -> userInfo.oidcUserService(collegeOidcUserService))
                .successHandler(roleBasedSuccessHandler())
                .failureHandler(googleLoginFailureHandler));
        }
        return http.build();
    }

    /**
     * Adds hd=<college domain> to the request sent to Google, so Google offers the college account first.
     * This is only a hint (anyone can remove it); CollegeOidcUserService does the real check.
     */
    private static OAuth2AuthorizationRequestResolver googleRequestResolver(ClientRegistrationRepository registrations,
                                                                           String allowedDomain) {
        DefaultOAuth2AuthorizationRequestResolver resolver = new DefaultOAuth2AuthorizationRequestResolver(
                registrations, OAuth2AuthorizationRequestRedirectFilter.DEFAULT_AUTHORIZATION_REQUEST_BASE_URI);
        resolver.setAuthorizationRequestCustomizer(request -> request
                .additionalParameters(parameters -> parameters.put("hd", allowedDomain)));
        return resolver;
    }

    /** After login, administrators go to the admin dashboard and customers to their home page. */
    private AuthenticationSuccessHandler roleBasedSuccessHandler() {
        return (request, response, authentication) -> {
            CanteenUserDetails user = (CanteenUserDetails) authentication.getPrincipal();
            response.sendRedirect(request.getContextPath() + (user.isAdmin() ? "/admin" : "/home"));
        };
    }

    /**
     * A failed login returns to the login page it came from (customer or administrator).
     * Wrong ID, wrong password and disabled account all show the same message, so nobody can find out
     * which IDs exist. If the database could not be reached, a different message says so honestly.
     */
    private AuthenticationFailureHandler loginFailureHandler() {
        return (request, response, exception) -> {
            boolean fromAdminPage = "admin".equals(request.getParameter("source"));
            String reason = exception instanceof InternalAuthenticationServiceException ? "unavailable" : "error";
            response.sendRedirect(request.getContextPath() + (fromAdminPage ? "/admin/login?" : "/login?") + reason);
        };
    }
}

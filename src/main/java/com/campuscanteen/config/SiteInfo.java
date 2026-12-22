package com.campuscanteen.config;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Who runs this website and how to reach them, shown on the home page, /privacy and /terms (app.site.* in
 * application.properties, filled from APP_NAME, APP_OPERATOR, APP_CONTACT_EMAIL and APP_POLICY_DATE).
 * Templates use it as "@site", for example ${@site.name}. An empty value means the default.
 */
@Component("site")
public class SiteInfo {

    private static final String DEFAULT_NAME = "GNITS Canteen";
    /** Longer names are cut off under the icon on a phone's home screen. */
    private static final int MAX_SHORT_NAME = 13;
    /** Change this (or set APP_POLICY_DATE) whenever the text of /privacy or /terms changes. */
    private static final String DEFAULT_POLICY_DATE = "2026-12-22";

    private final String name;
    private final String operator;
    private final String contactEmail;
    private final LocalDate policyDate;

    public SiteInfo(@Value("${app.site.name:}") String name, @Value("${app.site.operator:}") String operator,
                    @Value("${app.site.contact-email:}") String contactEmail,
                    @Value("${app.site.policy-date:}") String policyDate) {
        this.name = name.isBlank() ? DEFAULT_NAME : name.trim();
        this.operator = operator.isBlank() ? DEFAULT_NAME : operator.trim();
        this.contactEmail = contactEmail.trim();
        String date = policyDate.isBlank() ? DEFAULT_POLICY_DATE : policyDate.trim();
        try {
            this.policyDate = LocalDate.parse(date);
        } catch (DateTimeParseException e) {
            throw new IllegalStateException("APP_POLICY_DATE must look like 2026-12-22 (year-month-day), but it is '"
                    + date + "'.");
        }
    }

    public String getName() { return name; }

    /** The name under the app's icon: the full name if it fits, otherwise "Canteen". */
    public String getShortName() { return getName().length() <= MAX_SHORT_NAME ? getName() : "Canteen"; }

    public String getOperator() { return operator; }

    /** Empty if APP_CONTACT_EMAIL is not set; the pages then say "ask at the canteen counter". */
    public String getContactEmail() { return contactEmail; }

    /** For example "22 December 2026". */
    public String getPolicyDate() {
        return policyDate.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH));
    }
}

package com.campuscanteen.service;

/**
 * An expected problem whose message is safe and helpful to show to the user,
 * e.g. "Dosa is sold out. Please remove it."
 */
public class BusinessException extends RuntimeException {

    public BusinessException(String message) {
        super(message);
    }
}

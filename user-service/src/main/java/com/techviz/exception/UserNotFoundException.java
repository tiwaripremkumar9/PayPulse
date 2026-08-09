package com.techviz.exception;

public class UserNotFoundException extends RuntimeException {

    public UserNotFoundException(String mobileNumber) {
        super("No account found with mobile number '" + mobileNumber + "'");
    }
}

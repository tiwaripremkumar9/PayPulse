package com.techviz.exception;

public class MobileNumberAlreadyExistsException extends RuntimeException {

    public MobileNumberAlreadyExistsException(String mobileNumber) {
        super("An account with mobile number '" + mobileNumber + "' already exists");
    }
}

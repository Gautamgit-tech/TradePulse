package com.tradepulse.tradepulse.service;

public class InvalidFundsException extends RuntimeException {

    public InvalidFundsException(String message) {
        super(message);
    }
}

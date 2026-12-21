package com.campus.contest.ai.guard;

public class ModelAnswerParseException extends RuntimeException {

    public ModelAnswerParseException(String message) {
        super(message);
    }

    public ModelAnswerParseException(String message, Throwable cause) {
        super(message, cause);
    }
}

package com.ticketbooking.identity;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.nio.charset.StandardCharsets;

/**
 * A password an Account may choose: at least 8 characters, and at most 72 bytes in UTF-8, which is
 * all BCrypt reads (a longer one would be refused by the encoder rather than silently shortened).
 */
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = AccountPassword.Validator.class)
@interface AccountPassword {

    int MIN_CHARACTERS = 8;
    int MAX_BYTES = 72;

    String message() default "must be at least 8 characters";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    final class Validator implements ConstraintValidator<AccountPassword, String> {

        @Override
        public boolean isValid(String password, ConstraintValidatorContext context) {
            if (password == null || password.codePointCount(0, password.length()) < MIN_CHARACTERS) {
                return false;
            }
            if (password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
                context.disableDefaultConstraintViolation();
                context.buildConstraintViolationWithTemplate("must be at most 72 bytes (fewer letters with accents)")
                        .addConstraintViolation();
                return false;
            }
            return true;
        }
    }
}

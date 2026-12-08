package com.flowpilot.flowpilot_backend.identity;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
class RegistrationService {
    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;

    RegistrationService(UserRepository users, PasswordEncoder passwordEncoder) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
    }

    RegistrationResponse register(RegistrationRequest request) {
        var user = new User(request.email(), passwordEncoder.encode(request.password()), request.fullName());
        try {
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException exception) {
            if (exception.getCause() instanceof ConstraintViolationException violation
                    && "users_email_lower_uidx".equals(violation.getConstraintName())) {
                throw new EmailAlreadyRegisteredException(exception);
            }
            throw exception;
        }
        return new RegistrationResponse(user.getId(), request.email(), request.fullName());
    }

    static class EmailAlreadyRegisteredException extends RuntimeException {
        EmailAlreadyRegisteredException(Throwable cause) {
            super(cause);
        }
    }
}

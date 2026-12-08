package com.flowpilot.flowpilot_backend.identity;

import com.flowpilot.flowpilot_backend.web.RequiresCurrentAccount;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

@Service
@RequiresCurrentAccount
class UserProfileService {
    private final UserRepository users;

    UserProfileService(UserRepository users) {
        this.users = users;
    }

    @Transactional(readOnly = true)
    public Optional<ProfileResponse> findActiveProfile(UUID accountId) {
        return users.findById(accountId).filter(User::isActive)
                .map(user -> new ProfileResponse(user.getId(), user.getEmail(), user.getFullName(),
                        user.getStatus(), user.getTimezone()));
    }

    record ProfileResponse(UUID id, String email, String fullName, User.Status status, String timezone) {
    }
}

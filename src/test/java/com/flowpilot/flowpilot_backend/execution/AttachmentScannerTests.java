package com.flowpilot.flowpilot_backend.execution;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class AttachmentScannerTests {
    @Test
    void rejectsFlaggedFilesBeforeStorage() {
        assertRejected(bytes -> {
            assertThat(bytes.isReadOnly()).isTrue();
            return false;
        }, HttpStatus.UNPROCESSABLE_CONTENT);
    }

    @Test
    void scannerOutageFailsClosedBeforeStorage() {
        assertRejected(bytes -> { throw new IOException("fixture-private-storage-location"); },
                HttpStatus.SERVICE_UNAVAILABLE);
    }

    private void assertRejected(AttachmentScanner scanner, HttpStatus status) {
        var jdbc = mock(JdbcClient.class);
        var service = new TaskCollaboration(jdbc, mock(WorkflowExecutionService.class), null, Optional.of(scanner));
        var file = new MockMultipartFile("file", "receipt.txt", "text/plain", new byte[] { 't', 'e', 's', 't' });

        assertThatThrownBy(() -> service.upload(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), file))
                .isInstanceOfSatisfying(ResponseStatusException.class, error -> {
                    assertThat(error.getStatusCode()).isEqualTo(status);
                    assertThat(error.getMessage()).doesNotContain("fixture-private-storage-location");
                });
        verifyNoInteractions(jdbc);
    }
}

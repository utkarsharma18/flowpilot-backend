package com.flowpilot.flowpilot_backend.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;

@ExtendWith(OutputCaptureExtension.class)
class GlobalExceptionHandlerTests {

    @Test
    void reportsTheFailedConstraintWithoutExposingTheRejectedValue() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new ValidationProbeController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(post("/validation-probe")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":" "}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.errors[0].field").value("name"))
                .andExpect(jsonPath("$.errors[0].constraint").value("NotBlank"))
                .andExpect(jsonPath("$.errors[0].rejectedValue").doesNotHaveJsonPath());
    }

    @Test
    void malformedParameterDoesNotEchoItsValue() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new ValidationProbeController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(post("/parameter-probe").param("number", "fixture-sensitive-value"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("A request parameter has an invalid format."))
                .andExpect(content().string(not(containsString("fixture-sensitive-value"))));
    }

    @Test
    void unexpectedErrorsUseAServerGeneratedTraceWithoutLoggingTheExceptionMessage(CapturedOutput output)
            throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new ValidationProbeController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new RequestTraceFilter())
                .build();
        var response = mvc.perform(post("/failure-probe").header("X-Request-Id", "client-supplied"))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().exists("X-Request-Id"))
                .andExpect(content().string(not(containsString("fixture-sensitive-value"))))
                .andExpect(jsonPath("$.trace").doesNotHaveJsonPath())
                .andExpect(result -> jsonPath("$.traceId").value(result.getResponse().getHeader("X-Request-Id"))
                        .match(result))
                .andReturn().getResponse();
        assertThat(response.getHeader("X-Request-Id")).isNotEqualTo("client-supplied");
        assertThat(output.getOut()).contains("event=unexpected_api_error", response.getHeader("X-Request-Id"))
                .doesNotContain("fixture-sensitive-value");
    }

    @RestController
    static class ValidationProbeController {
        @PostMapping("/validation-probe")
        void accept(@Valid @RequestBody ProbeRequest request) {
        }

        @PostMapping("/failure-probe")
        void fail() {
            throw new IllegalStateException("fixture-sensitive-value");
        }

        @PostMapping("/parameter-probe")
        void parameter(@RequestParam int number) {
        }
    }

    record ProbeRequest(@NotBlank String name) {
    }
}

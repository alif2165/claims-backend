package com.chubb.apac.claims.web;

import com.chubb.apac.claims.claims.api.HandlerController;
import com.chubb.apac.claims.claims.application.ClaimCommandService;
import com.chubb.apac.claims.claims.application.ClaimQueryService;
import com.chubb.apac.claims.claims.domain.Claim;
import com.chubb.apac.claims.common.error.BusinessRuleException;
import com.chubb.apac.claims.common.error.ForbiddenException;
import com.chubb.apac.claims.common.error.InvalidTransitionException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Handler/manager commands: body validation and 403/409/422 mapping. */
@WebMvcTest(controllers = HandlerController.class, properties = "claims.region=SG")
class HandlerControllerTest {

    private static final UUID ID = UUID.randomUUID();

    @Autowired
    MockMvc mvc;
    @MockitoBean
    ClaimCommandService commands;
    @MockitoBean
    ClaimQueryService queries;

    @Test
    void settleNeedsAPositiveAssessedLoss() throws Exception {
        mvc.perform(asHandler(post("/api/claims/" + ID + "/settle")).content("{\"assessedLoss\": 0}"))
                .andExpect(status().isBadRequest());
        mvc.perform(asHandler(post("/api/claims/" + ID + "/settle")).content("{\"note\": \"x\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(commands);
    }

    @Test
    void rejectNeedsAKnownReasonCode() throws Exception {
        mvc.perform(asHandler(post("/api/claims/" + ID + "/reject")).content("{\"reason\": \"x\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(asHandler(post("/api/claims/" + ID + "/reject")).content("{\"reasonCode\": \"BECAUSE\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(commands);
    }

    @Test
    void otherBodiesAreValidated() throws Exception {
        mvc.perform(asHandler(put("/api/claims/" + ID + "/reserve")).content("{\"amount\": -1}"))
                .andExpect(status().isBadRequest());
        mvc.perform(asHandler(post("/api/claims/" + ID + "/information-requests")).content("{\"question\": \"\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(asHandler(post("/api/claims/" + ID + "/reassign")).content("{\"reason\": \"away\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(commands);
    }

    @Test
    void invalidTransitionGives409() throws Exception {
        when(commands.settle(any(), eq(ID), any(), any()))
                .thenThrow(new InvalidTransitionException("cannot move from AWAITING_INFORMATION to SETTLED"));
        mvc.perform(asHandler(post("/api/claims/" + ID + "/settle")).content("{\"assessedLoss\": 5000}"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Invalid claim state"));
    }

    @Test
    void concurrentUpdateGives409() throws Exception {
        when(commands.assign(any(), eq(ID))).thenThrow(new ObjectOptimisticLockingFailureException(Claim.class, ID));
        mvc.perform(asHandler(post("/api/claims/" + ID + "/assign")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Concurrent update"));
    }

    @Test
    void businessRuleGives422AndForbiddenGives403() throws Exception {
        when(commands.settle(any(), eq(ID), any(), any()))
                .thenThrow(new BusinessRuleException("Claim is not covered"));
        mvc.perform(asHandler(post("/api/claims/" + ID + "/settle")).content("{\"assessedLoss\": 5000}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value("Claim is not covered"));

        when(commands.assign(any(), eq(ID))).thenThrow(new ForbiddenException("other team"));
        mvc.perform(asHandler(post("/api/claims/" + ID + "/assign")))
                .andExpect(status().isForbidden());
    }

    private static MockHttpServletRequestBuilder asHandler(MockHttpServletRequestBuilder request) {
        return request.contentType(MediaType.APPLICATION_JSON)
                .header("X-Actor-Id", "sg-motor-handler-1").header("X-Actor-Role", "HANDLER");
    }
}

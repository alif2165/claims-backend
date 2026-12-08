package com.chubb.apac.claims.web;

import com.chubb.apac.claims.claims.api.ClaimantController;
import com.chubb.apac.claims.claims.application.ClaimCommandService;
import com.chubb.apac.claims.claims.application.ClaimQueryService;
import com.chubb.apac.claims.claims.domain.Claim;
import com.chubb.apac.claims.common.LineOfBusiness;
import com.chubb.apac.claims.common.error.BusinessRuleException;
import com.chubb.apac.claims.common.error.ForbiddenException;
import com.chubb.apac.claims.common.error.NotFoundException;
import com.chubb.apac.claims.policy.CoverageCheck;
import com.chubb.apac.claims.policy.Peril;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Web layer only (services mocked): request validation, identity headers and the mapping of
 * domain exceptions to RFC 7807 problem responses.
 */
@WebMvcTest(controllers = ClaimantController.class, properties = "claims.region=SG")
class ClaimantControllerTest {

    private static final String VALID_REPORT = """
            {"lineOfBusiness": "MOTOR", "peril": "THEFT", "incidentDate": "2026-11-30",
             "incidentDescription": "Car stolen", "claimant": {"name": "Tan Wei", "email": "tan@example.com"}}
            """;

    @Autowired
    MockMvc mvc;
    @MockitoBean
    ClaimCommandService commands;
    @MockitoBean
    ClaimQueryService queries;

    @Test
    void validReportReturns201WithLocation() throws Exception {
        Claim claim = sampleClaim();
        when(commands.report(any(), any())).thenReturn(claim);

        perform(asClaimant(post("/api/claims")).content(VALID_REPORT))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/claims/" + claim.getId()))
                .andExpect(jsonPath("$.claimNumber").value("CLM-SG-2026-000001"))
                .andExpect(jsonPath("$.coverageVerdict").value("COVERED"));
    }

    @Test
    void missingIdentityHeadersGive401Problem() throws Exception {
        perform(post("/api/claims").contentType(MediaType.APPLICATION_JSON).content(VALID_REPORT))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.title").value("Unauthenticated"));
        verifyNoInteractions(commands);
    }

    @Test
    void unknownRoleGives401() throws Exception {
        perform(post("/api/claims").contentType(MediaType.APPLICATION_JSON).content(VALID_REPORT)
                .header("X-Actor-Id", "x").header("X-Actor-Role", "ADMIN"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void missingRequiredFieldsGive400() throws Exception {
        perform(asClaimant(post("/api/claims")).content("""
                {"incidentDate": "2026-11-30", "incidentDescription": "", "claimant": {"name": "Tan"}}
                """))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        verifyNoInteractions(commands);
    }

    @Test
    void futureIncidentDateAndBadEmailGive400() throws Exception {
        perform(asClaimant(post("/api/claims")).content("""
                {"lineOfBusiness": "MOTOR", "peril": "THEFT", "incidentDate": "2099-01-01",
                 "incidentDescription": "x", "claimant": {"name": "Tan", "email": "not-an-email"}}
                """))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(commands);
    }

    @Test
    void unknownPerilOrMalformedJsonGive400() throws Exception {
        perform(asClaimant(post("/api/claims")).content(VALID_REPORT.replace("THEFT", "EARTHQUAKE")))
                .andExpect(status().isBadRequest());
        perform(asClaimant(post("/api/claims")).content("{not json"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void businessRuleFromServiceGives422Problem() throws Exception {
        when(commands.report(any(), any())).thenThrow(new BusinessRuleException("No MOTOR policy found"));
        perform(asClaimant(post("/api/claims")).content(VALID_REPORT))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.title").value("Business rule violated"))
                .andExpect(jsonPath("$.detail").value("No MOTOR policy found"));
    }

    @Test
    void notFoundGives404AndBadIdGives400() throws Exception {
        UUID id = UUID.randomUUID();
        when(queries.getClaim(any(), eq(id))).thenThrow(new NotFoundException("Claim " + id + " not found"));
        perform(asClaimant(get("/api/claims/" + id)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
        perform(asClaimant(get("/api/claims/not-a-uuid")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void forbiddenFromServiceGives403() throws Exception {
        UUID id = UUID.randomUUID();
        when(commands.withdraw(any(), eq(id), any())).thenThrow(new ForbiddenException("not yours"));
        perform(asClaimant(post("/api/claims/" + id + "/withdraw")).content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.title").value("Forbidden"));
    }

    @Test
    void blankInformationResponseGives400() throws Exception {
        UUID id = UUID.randomUUID();
        perform(asClaimant(post("/api/claims/" + id + "/information-requests/" + UUID.randomUUID() + "/response"))
                .content("{\"response\": \" \"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(commands);
    }

    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request);
    }

    private static MockHttpServletRequestBuilder asClaimant(MockHttpServletRequestBuilder request) {
        return request.contentType(MediaType.APPLICATION_JSON)
                .header("X-Actor-Id", "cust-1").header("X-Actor-Role", "CLAIMANT");
    }

    static Claim sampleClaim() {
        return Claim.report("CLM-SG-2026-000001", "cust-1", "SG-MOTOR-0002", UUID.randomUUID(), "SG",
                LineOfBusiness.MOTOR, Peril.THEFT,
                new CoverageCheck(List.of(), new BigDecimal("80000"), new BigDecimal("1000")),
                LocalDate.parse("2026-11-30"), "Car stolen", Map.of(), "SGD", "SG-MOTOR",
                Instant.parse("2026-12-01T00:00:00Z"));
    }
}

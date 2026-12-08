package com.chubb.apac.claims.web;

import com.chubb.apac.claims.common.ClockConfig;
import com.chubb.apac.claims.common.error.BusinessRuleException;
import com.chubb.apac.claims.common.error.ForbiddenException;
import com.chubb.apac.claims.workload.WorkloadController;
import com.chubb.apac.claims.workload.WorkloadQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Manager endpoints: parameter parsing and error mapping. */
@WebMvcTest(controllers = WorkloadController.class, properties = "claims.region=SG")
@Import(ClockConfig.class)
class WorkloadControllerTest {

    @Autowired
    MockMvc mvc;
    @MockitoBean
    WorkloadQueryService queries;

    @Test
    void unknownGroupByGives422() throws Exception {
        when(queries.exposure(any(), eq("colour"))).thenThrow(new BusinessRuleException("groupBy must be ..."));
        mvc.perform(get("/api/exposure?groupBy=colour").header("X-Actor-Id", "sg-motor-manager")
                        .header("X-Actor-Role", "MANAGER"))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void badDateParameterGives400() throws Exception {
        mvc.perform(get("/api/teams/SG-MOTOR/performance?from=yesterday").header("X-Actor-Id", "sg-motor-manager")
                        .header("X-Actor-Role", "MANAGER"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void forbiddenFromServiceGives403() throws Exception {
        when(queries.teamWorkload(any(), eq("SG-PROPERTY"))).thenThrow(new ForbiddenException("not your team"));
        mvc.perform(get("/api/teams/SG-PROPERTY/workload").header("X-Actor-Id", "sg-motor-manager")
                        .header("X-Actor-Role", "MANAGER"))
                .andExpect(status().isForbidden());
    }

    @Test
    void missingHeadersGive401() throws Exception {
        mvc.perform(get("/api/exposure")).andExpect(status().isUnauthorized());
    }
}

package com.chubb.apac.claims.common.configuration;

import com.chubb.apac.claims.claims.controller.HandlerController;
import com.chubb.apac.claims.claims.service.ClaimCommandService;
import com.chubb.apac.claims.claims.service.ClaimQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** A browser app on an allowed origin can call the API, identity headers included; others can't. */
@WebMvcTest(controllers = HandlerController.class, properties = "claims.region=SG")
class CorsTest {

    private static final String FRONT_END = "http://localhost:3000";

    @Autowired
    MockMvc mvc;
    @MockitoBean
    ClaimCommandService commands;
    @MockitoBean
    ClaimQueryService queries;

    @Test
    void preflightFromAllowedOriginPermitsIdentityHeaders() throws Exception {
        mvc.perform(options("/api/handler/queue")
                        .header(HttpHeaders.ORIGIN, FRONT_END)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "X-Actor-Id, X-Actor-Role"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, FRONT_END))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, containsString("X-Actor-Id")));
    }

    @Test
    void preflightFromUnknownOriginIsRefused() throws Exception {
        mvc.perform(options("/api/handler/queue")
                        .header(HttpHeaders.ORIGIN, "https://evil.example")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
                .andExpect(status().isForbidden());
    }

    @Test
    void actualRequestCarriesTheAllowOriginHeader() throws Exception {
        when(queries.queue(any(), any())).thenReturn(Page.empty());
        mvc.perform(get("/api/handler/queue")
                        .header(HttpHeaders.ORIGIN, FRONT_END)
                        .header("X-Actor-Id", "sg-motor-handler-1")
                        .header("X-Actor-Role", "HANDLER"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, FRONT_END));
    }
}

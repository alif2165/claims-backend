package com.chubb.apac.claims.common.configuration;

import com.chubb.apac.claims.common.Actor;
import com.chubb.apac.claims.common.ActorArgumentResolver;
import com.chubb.apac.claims.common.Role;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.HeaderParameter;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springdoc.core.utils.SpringDocUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Arrays;

/** Swagger UI: show the stub identity headers instead of an "actor" object parameter. */
@Configuration
public class OpenApiConfig {

    static {
        SpringDocUtils.getConfig().addRequestWrapperToIgnore(Actor.class);
    }

    @Bean
    OpenAPI claimsOpenApi() {
        return new OpenAPI().info(new Info().title("Claims Backend API").version("0.1.0")
                .description("Claimant, handler and manager endpoints. Identity is stubbed via X-Actor-Id / "
                        + "X-Actor-Role headers (e.g. cust-001/CLAIMANT, sg-motor-handler-1/HANDLER, "
                        + "sg-motor-manager/MANAGER)."));
    }

    @Bean
    OperationCustomizer actorHeaders() {
        return (operation, handlerMethod) -> {
            boolean needsActor = Arrays.stream(handlerMethod.getMethodParameters())
                    .anyMatch(p -> p.getParameterType().equals(Actor.class));
            if (needsActor) {
                operation.addParametersItem(new HeaderParameter().name(ActorArgumentResolver.ACTOR_ID_HEADER)
                        .required(true).schema(new StringSchema()));
                StringSchema roles = new StringSchema();
                Arrays.stream(Role.values()).forEach(r -> roles.addEnumItem(r.name()));
                operation.addParametersItem(new HeaderParameter().name(ActorArgumentResolver.ACTOR_ROLE_HEADER)
                        .required(true).schema(roles));
            }
            return operation;
        };
    }
}

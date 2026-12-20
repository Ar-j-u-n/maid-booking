package com.example.maidbooking.infrastructure.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Title, description and sign-in scheme for the generated API docs at /swagger-ui.html. The scheme gives Swagger UI
 * its Authorize button: paste the token from {@code POST /api/v1/auth/verify} and every call sends
 * {@code Authorization: Bearer <token>}, as the apps do. Calls that need no sign-in ignore it.
 */
@Configuration
public class OpenApiConfig {

    static final String SESSION = "session";

    @Bean
    public OpenAPI maidBookingOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Maid booking API")
                        .version("0.1.0")
                        .description("""
                                Onboard maids, search by locality, service and time window, book (instant, scheduled \
                                or recurring), pay per visit and cancel with refunds. Times are ISO-8601 with an offset. \
                                Payments need an Idempotency-Key header: sending the same request again with the same \
                                key returns the first payment and charges nothing. The mock gateway declines any \
                                instrument that contains "decline". The partner app (for the professionals) signs in by \
                                mobile, accepts or declines bookings, starts visits with the customer's 4-digit code, \
                                completes them and reads its earnings. The web console is at /.

                                To try signed-in calls: POST /api/v1/auth/code with a mobile number, then \
                                POST /api/v1/auth/verify with the code (123456 in the dev profile), and paste the \
                                returned token into Authorize."""))
                .components(new Components().addSecuritySchemes(SESSION, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .description("The session token from POST /api/v1/auth/verify.")))
                .addSecurityItem(new SecurityRequirement().addList(SESSION));
    }
}

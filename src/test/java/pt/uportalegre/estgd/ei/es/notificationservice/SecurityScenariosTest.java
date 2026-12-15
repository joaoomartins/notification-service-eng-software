package pt.uportalegre.estgd.ei.es.notificationservice;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static pt.uportalegre.estgd.ei.es.notificationservice.TestTokens.READ;
import static pt.uportalegre.estgd.ei.es.notificationservice.TestTokens.SEND;

// The security scenarios of Phase 5, with two applications that have different permissions:
//   billing-app: notifications.send
//   auth-app:    notifications.send + notifications.read
@SpringBootTest
@ActiveProfiles("test")
@Import(TestTokens.DecoderConfig.class)
class SecurityScenariosTest {

    private static final String API = "/api/v1/notifications";

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void requestWithoutAuthentication_ShouldReturnUnauthorized() throws Exception {
        mockMvc.perform(email(post(API)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void requestWithValidAuthentication_ShouldBeAccepted() throws Exception {
        mockMvc.perform(email(post(API).header("Authorization", TestTokens.bearer("billing-app", SEND))))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.sourceApplication").value("billing-app"));
    }

    @Test
    void requestWithInvalidCredentials_ShouldReturnUnauthorized() throws Exception {
        mockMvc.perform(email(post(API).header("Authorization", TestTokens.bearerSignedWithUnknownKey("billing-app", SEND))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void applicationWithoutPermission_ShouldBeForbidden() throws Exception {
        long id = create("billing-app", SEND);

        mockMvc.perform(get(API + "/" + id).header("Authorization", TestTokens.bearer("billing-app", SEND)))
                .andExpect(status().isForbidden());
    }

    @Test
    void applicationWithPermission_ShouldBeAllowed() throws Exception {
        long id = create("auth-app", SEND, READ);

        mockMvc.perform(get(API + "/" + id).header("Authorization", TestTokens.bearer("auth-app", SEND, READ)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceApplication").value("auth-app"));
    }

    @Test
    void simultaneousUseByApplicationsWithDifferentPermissions_ShouldKeepThemApart() throws Exception {
        List<Callable<String>> calls = new ArrayList<>();

        for (int i = 0; i < 10; i++) {
            calls.add(() -> "billing-app:" + readStatus("billing-app", create("billing-app", SEND), SEND));
            calls.add(() -> "auth-app:" + readStatus("auth-app", create("auth-app", SEND, READ), SEND, READ));
        }

        List<String> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            for (Future<String> future : pool.invokeAll(calls)) {
                results.add(future.get());
            }
        }

        assertEquals(10, results.stream().filter("billing-app:403"::equals).count());
        assertEquals(10, results.stream().filter("auth-app:200"::equals).count());
    }

    private int readStatus(String application, long id, String... scopes) throws Exception {
        return mockMvc.perform(get(API + "/" + id).header("Authorization", TestTokens.bearer(application, scopes)))
                .andReturn().getResponse().getStatus();
    }

    private long create(String application, String... scopes) throws Exception {
        String body = mockMvc.perform(email(post(API).header("Authorization", TestTokens.bearer(application, scopes))))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();

        return ((Number) JsonPath.read(body, "$.notificationId")).longValue();
    }

    private MockHttpServletRequestBuilder email(MockHttpServletRequestBuilder request) {
        return request.contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"content":"Your invoice is ready","sendEmail":true,"subject":"Invoice","to":"customer@example.com"}
                        """);
    }
}

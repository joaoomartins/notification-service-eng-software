package pt.uportalegre.estgd.ei.es.notificationservice;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import pt.uportalegre.estgd.ei.es.notificationservice.service.DeliveryProcessor;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Uses the API exactly as an external application would: HTTP + JSON, no direct access to the database.
@SpringBootTest
@ActiveProfiles("test")
class NotificationApiTest {

    private static final String API = "/api/v1/notifications";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private DeliveryProcessor deliveryProcessor;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void createSms_ShouldReturnCreatedWithPendingStatus() throws Exception {
        mockMvc.perform(post(API).contentType(MediaType.APPLICATION_JSON).content(smsJson("auth-app")))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.sourceApplication").value("auth-app"))
                .andExpect(jsonPath("$.type").value("SMS"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.priority").value("HIGH"));
    }

    @Test
    void createEmail_ShouldReturnCreatedWithPendingStatus() throws Exception {
        String body = """
                {"sourceApplication":"billing-app","type":"EMAIL","content":"Invoice ready",
                 "subject":"Invoice","to":"customer@example.com","priority":"NORMAL"}
                """;

        mockMvc.perform(post(API).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.sourceApplication").value("billing-app"))
                .andExpect(jsonPath("$.type").value("EMAIL"))
                .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void queryStatus_ShouldReturnTheNotificationCreatedByTheApplication() throws Exception {
        long id = createSms("status-app");

        mockMvc.perform(get(API + "/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.sourceApplication").value("status-app"))
                .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void queryResult_BeforeProcessing_ShouldShowNoAttempts() throws Exception {
        long id = createSms("result-app");

        mockMvc.perform(get(API + "/" + id + "/result"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.attemptCount").value(0))
                .andExpect(jsonPath("$.attempts.length()").value(0));
    }

    @Test
    void queryResult_AfterProcessing_ShouldShowSentSms() throws Exception {
        MvcResult created = createSmsResult("sent-app");
        long id = idOf(created);
        long deliveryId = ((Number) JsonPath.read(created.getResponse().getContentAsString(), "$.deliveryId")).longValue();

        assertTrue(deliveryProcessor.claim(deliveryId, "test-processor"));
        deliveryProcessor.process(deliveryId, "test-processor");

        mockMvc.perform(get(API + "/" + id))
                .andExpect(jsonPath("$.status").value("SENT"));
        mockMvc.perform(get(API + "/" + id + "/result"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("SMS"))
                .andExpect(jsonPath("$.status").value("SENT"))
                .andExpect(jsonPath("$.attemptCount").value(1))
                .andExpect(jsonPath("$.attempts[0].result").value("SUCCESS"));
    }

    @Test
    void listBySourceApplication_ShouldSeparateSeveralApplications() throws Exception {
        createSms("list-app-a");
        createSms("list-app-a");
        createSms("list-app-b");

        mockMvc.perform(get(API).param("sourceApplication", "list-app-a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].sourceApplication").value("list-app-a"));
        mockMvc.perform(get(API).param("sourceApplication", "list-app-b"))
                .andExpect(jsonPath("$.length()").value(1));
        mockMvc.perform(get(API).param("sourceApplication", "unknown-app"))
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void create_WithoutSourceApplication_ShouldReturnBadRequest() throws Exception {
        String body = """
                {"type":"SMS","content":"Hi","phoneNumber":"+351912345678"}
                """;

        mockMvc.perform(post(API).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("sourceApplication is required"));
    }

    @Test
    void createSms_WithoutPhoneNumber_ShouldReturnBadRequest() throws Exception {
        String body = """
                {"sourceApplication":"auth-app","type":"SMS","content":"Hi"}
                """;

        mockMvc.perform(post(API).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("A phone number is required."));
    }

    @Test
    void createEmail_WithoutSubject_ShouldReturnBadRequest() throws Exception {
        String body = """
                {"sourceApplication":"billing-app","type":"EMAIL","content":"Hi","to":"a@example.com"}
                """;

        mockMvc.perform(post(API).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("A subject is required for EMAIL notifications."));
    }

    @Test
    void create_WithUnknownType_ShouldReturnBadRequest() throws Exception {
        String body = """
                {"sourceApplication":"auth-app","type":"PIGEON","content":"Hi"}
                """;

        mockMvc.perform(post(API).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
    }

    @Test
    void queryStatus_OfUnknownNotification_ShouldReturnNotFound() throws Exception {
        mockMvc.perform(get(API + "/999999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Notification not found: 999999"));
    }

    private long createSms(String sourceApplication) throws Exception {
        return idOf(createSmsResult(sourceApplication));
    }

    private MvcResult createSmsResult(String sourceApplication) throws Exception {
        return mockMvc.perform(post(API).contentType(MediaType.APPLICATION_JSON).content(smsJson(sourceApplication)))
                .andExpect(status().isCreated())
                .andReturn();
    }

    private long idOf(MvcResult result) throws Exception {
        return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();
    }

    private String smsJson(String sourceApplication) {
        return """
                {"sourceApplication":"%s","type":"SMS","content":"Your code is 1234",
                 "phoneNumber":"+351912345678","priority":"HIGH"}
                """.formatted(sourceApplication);
    }
}

package br.com.sport.accesscontrol;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class AccessControlApiApplicationTests {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("access_control")
            .withUsername("access_user")
            .withPassword("access_pass");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @Test
    void contextLoads() {
        assertThat(mockMvc).isNotNull();
    }

    @Test
    void healthEndpointsReturnOk() throws Exception {
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"));

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void loginWithValidCredentialsReturnsJwt() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "admin@empresa.local",
                                  "password": "TroqueEsta@Senha1"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.user.role").value("ADMIN"));
    }

    @Test
    void loginWithInvalidCredentialsReturnsUnauthorized() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "admin@empresa.local",
                                  "password": "wrong"
                                }
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void protectedEndpointWithoutTokenReturnsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/employees"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void publicVisitorRegistrationCreatesGuestWithoutToken() throws Exception {
        mockMvc.perform(multipart("/api/public/visitor-registration")
                        .file(facePhoto())
                        .param("fullName", "Visitante Publico")
                        .param("cpf", "529.982.247-25")
                        .param("email", "visitante.publico@empresa.local")
                        .param("phone", "81999990000")
                        .param("invitedDay", "2026-06-01")
                        .param("invitedLounge", "Front 1"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fullName").value("Visitante Publico"))
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.facePhotoReceived").value(true))
                .andExpect(jsonPath("$.cpf").doesNotExist())
                .andExpect(jsonPath("$.inviteToken").doesNotExist());
    }

    @Test
    void publicVisitorRegistrationRejectsInvalidUpload() throws Exception {
        var invalidFile = new MockMultipartFile(
                "facePhoto",
                "face.txt",
                MediaType.TEXT_PLAIN_VALUE,
                "not-an-image".getBytes()
        );

        mockMvc.perform(multipart("/api/public/visitor-registration")
                        .file(invalidFile)
                        .param("fullName", "Visitante Upload")
                        .param("cpf", "11144477735")
                        .param("email", "visitante.upload@empresa.local")
                        .param("phone", "81999990000")
                        .param("invitedDay", "2026-06-01")
                        .param("invitedLounge", "Front 1"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void publicEmployeeRegistrationCreatesActiveEmployeeWithoutTokenAndCpfCheckDetectsDuplicate() throws Exception {
        var cpf = "246.813.579-28";
        mockMvc.perform(get("/api/public/employees/check-cpf")
                        .param("cpf", cpf))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registered").value(false));

        mockMvc.perform(multipart("/api/public/employees/register")
                        .file(new MockMultipartFile("face_photo", "face.png", MediaType.IMAGE_PNG_VALUE, facePhoto().getBytes()))
                        .param("full_name", "Colaborador Publico")
                        .param("cpf", cpf)
                        .param("email", "colaborador.publico@empresa.local")
                        .param("phone", "81999990000"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.full_name").value("Colaborador Publico"))
                .andExpect(jsonPath("$.message").value("Cadastro realizado com sucesso"))
                .andExpect(jsonPath("$.cpf").doesNotExist());

        mockMvc.perform(get("/api/public/employees/check-cpf")
                        .param("cpf", cpf))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registered").value(true));
    }

    @Test
    void adminAccessesProtectedEndpoint() throws Exception {
        mockMvc.perform(get("/api/employees")
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk());
    }

    @Test
    void hrAccessesEmployees() throws Exception {
        var token = tokenForRegisteredUser("hr-" + UUID.randomUUID() + "@empresa.local", "HR");

        mockMvc.perform(get("/api/employees")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    @Test
    void securityViewerDoesNotCreateEmployee() throws Exception {
        var token = tokenForRegisteredUser("viewer-" + UUID.randomUUID() + "@empresa.local", "SECURITY_VIEWER");

        mockMvc.perform(post("/api/employees")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(employeePayload()))
                .andExpect(status().isForbidden());
    }

    @Test
    void securityViewerAccessesDashboardSummary() throws Exception {
        var token = tokenForRegisteredUser("viewer-" + UUID.randomUUID() + "@empresa.local", "SECURITY_VIEWER");

        mockMvc.perform(get("/api/dashboard/summary")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalEmployees").isNumber())
                .andExpect(jsonPath("$.totalDevices").isNumber())
                .andExpect(jsonPath("$.todayEvents").isNumber())
                .andExpect(jsonPath("$.deniedAccesses").isNumber());
    }


    @Test
    void createsEmployee() throws Exception {
        createEmployee();
    }

    @Test
    void createsArea() throws Exception {
        createArea();
    }

    @Test
    void createsDevice() throws Exception {
        var areaId = createArea();
        createDevice(areaId);
    }

    @Test
    void simulatesAccessEvent() throws Exception {
        var employeeId = createEmployee();
        var areaId = createArea();
        var deviceId = createDevice(areaId);

        var payload = """
                {
                  "personType": "EMPLOYEE",
                  "personId": "%s",
                  "deviceId": "%s",
                  "eventType": "ENTRY",
                  "accessResult": "ALLOWED",
                  "origin": "SIMULATION",
                  "rawPayload": {
                    "source": "test"
                  }
                }
                """.formatted(employeeId, deviceId);

        mockMvc.perform(post("/api/access-events/simulate")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.personType").value("EMPLOYEE"))
                .andExpect(jsonPath("$.personId").value(employeeId.toString()))
                .andExpect(jsonPath("$.deviceId").value(deviceId.toString()))
                .andExpect(jsonPath("$.areaId").value(areaId.toString()))
                .andExpect(jsonPath("$.accessResult").value("ALLOWED"));
    }

    @Test
    void registersManualReleaseWithAuthenticatedOperator() throws Exception {
        var areaId = createArea();
        var deviceId = createDevice(areaId);
        var token = adminToken();

        mockMvc.perform(post("/api/access-events/manual-release")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "personName": "Visitante Manual",
                                  "personCpf": "123.456.789-01",
                                  "deviceId": "%s",
                                  "reason": "Reconhecimento facial falhou",
                                  "operatorObservation": "Conferido em lista fisica"
                                }
                                """.formatted(deviceId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.eventType").value("MANUAL_ADMIN_RELEASE"))
                .andExpect(jsonPath("$.accessResult").value("ALLOWED"))
                .andExpect(jsonPath("$.releaseMethod").value("MANUAL_ADMIN_RELEASE"))
                .andExpect(jsonPath("$.operatorUserId").isNotEmpty())
                .andExpect(jsonPath("$.personCpf").value("12345678901"))
                .andExpect(jsonPath("$.manualReason").value("Reconhecimento facial falhou"));
    }

    @Test
    void manualReleaseRequiresAuthenticationAndAuthorizedRole() throws Exception {
        var areaId = createArea();
        var deviceId = createDevice(areaId);
        var payload = """
                {
                  "personName": "Visitante Manual",
                  "personCpf": "123.456.789-01",
                  "deviceId": "%s",
                  "reason": "Reconhecimento facial falhou",
                  "operatorObservation": "Conferido em lista fisica"
                }
                """.formatted(deviceId);

        mockMvc.perform(post("/api/access-events/manual-release")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isUnauthorized());

        var viewerToken = tokenForRegisteredUser("viewer-manual-" + UUID.randomUUID() + "@empresa.local", "SECURITY_VIEWER");
        mockMvc.perform(post("/api/access-events/manual-release")
                        .header("Authorization", "Bearer " + viewerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden());
    }

    @Test
    void searchesAccessEventsWithPaginationAndFilters() throws Exception {
        var areaId = createArea();
        var deviceId = createDevice(areaId);
        var token = adminToken();

        mockMvc.perform(post("/api/access-events/manual-release")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "personName": "Busca Operacional",
                                  "personCpf": "987.654.321-00",
                                  "deviceId": "%s",
                                  "reason": "Teste de busca",
                                  "operatorObservation": "Filtro CPF nome status"
                                }
                                """.formatted(deviceId)))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/access-events")
                        .header("Authorization", "Bearer " + token)
                        .param("page", "0")
                        .param("size", "10")
                        .param("personName", "Busca")
                        .param("personCpf", "98765432100")
                        .param("accessResult", "ALLOWED")
                        .param("manualOnly", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray())
                .andExpect(jsonPath("$.content[0].personName").value("Busca Operacional"))
                .andExpect(jsonPath("$.content[0].personCpf").value("98765432100"))
                .andExpect(jsonPath("$.content[0].accessResult").value("ALLOWED"))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(10))
                .andExpect(jsonPath("$.totalElements").isNumber())
                .andExpect(jsonPath("$.totalPages").isNumber());
    }

    private UUID createEmployee() throws Exception {
        var result = mockMvc.perform(post("/api/employees")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(employeePayload()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fullName").value("Colaborador Exemplo"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andReturn();

        return idFrom(result.getResponse().getContentAsString());
    }

    private String employeePayload() {
        var suffix = Math.abs(UUID.randomUUID().hashCode());
        return """
                {
                  "fullName": "Colaborador Exemplo",
                  "cpf": "52998224725",
                  "email": "colaborador.%s@empresa.local",
                  "password": "TroqueEsta@Senha1",
                  "role": "HR",
                  "phone": "81999990000",
                  "registrationNumber": "EMP-%s",
                  "status": "ACTIVE"
                }
                """.formatted(suffix, suffix);
    }

    private UUID createArea() throws Exception {
        var payload = """
                {
                  "name": "Ilha do Retiro - Social",
                  "description": "Acesso social"
                }
                """;

        var result = mockMvc.perform(post("/api/areas")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Ilha do Retiro - Social"))
                .andReturn();

        return idFrom(result.getResponse().getContentAsString());
    }

    private UUID createDevice(UUID areaId) throws Exception {
        var payload = """
                {
                  "name": "Catraca Social 01",
                  "model": "Intelbras SS 5530 MF FACE",
                  "serialNumber": "INTELBRAS-%s",
                  "ipAddress": "192.168.10.50",
                  "location": "Entrada social",
                  "operationType": "ENTRY_EXIT",
                  "status": "UNKNOWN",
                  "areaId": "%s"
                }
                """.formatted(UUID.randomUUID(), areaId);

        var result = mockMvc.perform(post("/api/devices")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Catraca Social 01"))
                .andExpect(jsonPath("$.areaId").value(areaId.toString()))
                .andReturn();

        return idFrom(result.getResponse().getContentAsString());
    }

    private UUID idFrom(String json) throws Exception {
        JsonNode node = objectMapper.readTree(json);
        return UUID.fromString(node.get("id").asText());
    }

    private MockMultipartFile facePhoto() {
        var bytes = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/p9sAAAAASUVORK5CYII=");
        return new MockMultipartFile("facePhoto", "face.png", MediaType.IMAGE_PNG_VALUE, bytes);
    }

    private String adminToken() throws Exception {
        return login("admin@empresa.local", "TroqueEsta@Senha1");
    }

    private String tokenForRegisteredUser(String email, String role) throws Exception {
        mockMvc.perform(post("/api/auth/register")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Test User",
                                  "email": "%s",
                                  "password": "TroqueEsta@Senha1",
                                  "role": "%s"
                                }
                                """.formatted(email, role)))
                .andExpect(status().isCreated());

        return login(email, "TroqueEsta@Senha1");
    }

    private String login(String email, String password) throws Exception {
        var result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "%s",
                                  "password": "%s"
                                }
                                """.formatted(email, password)))
                .andExpect(status().isOk())
                .andReturn();

        return objectMapper.readTree(result.getResponse().getContentAsString()).get("accessToken").asText();
    }
}

package com.myhourly.jewellery.customer;

import com.myhourly.jewellery.customer.entity.Customer;
import com.myhourly.jewellery.customer.repository.CustomerRepository;
import com.myhourly.jewellery.security.entity.User;
import com.myhourly.jewellery.security.enums.Role;
import com.myhourly.jewellery.security.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Runs the customer API through the real security chain (JWT login, method security)
 * against an H2 database built from the JPA mappings.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CustomerApiE2ETest {

    private static final String ADMIN = "admin@test.local";
    private static final String ADMIN_PASS = "test-admin-pass";
    private static final String STAFF = "customer-staff@test.local";
    private static final String STAFF_PASS = "staff-pass";

    private static final AtomicInteger SEQ = new AtomicInteger();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private UserRepository users;

    @Autowired
    private PasswordEncoder encoder;

    @Autowired
    private CustomerRepository customers;

    @BeforeEach
    void seedStaff() {
        if (!users.existsByEmailIgnoreCase(STAFF)) {
            users.save(new User("Customer Staff", STAFF, encoder.encode(STAFF_PASS), Role.SALES_STAFF));
        }
    }

    @Test
    @DisplayName("anonymous calls are rejected with 401")
    void anonymousRejected() throws Exception {
        mvc.perform(get("/api/customers")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/customers").contentType(MediaType.APPLICATION_JSON).content(body(nextPhone(), "a@b.com")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("staff can create, read, list and update customers")
    void staffCrud() throws Exception {
        String staff = token(STAFF, STAFF_PASS);
        String phone = nextPhone();

        JsonNode created = read(mvc.perform(auth(post("/api/customers"), staff)
                        .content(body(phone, "Crud." + phone + "@Example.com")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value("crud." + phone + "@example.com"))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.createdAt").exists()));
        long id = created.path("id").asLong();

        mvc.perform(auth(get("/api/customers/" + id), staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phone").value(phone));

        mvc.perform(auth(get("/api/customers"), staff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == " + id + ")]").exists());

        String newPhone = nextPhone();
        mvc.perform(auth(put("/api/customers/" + id), staff).content(body(newPhone, "updated." + newPhone + "@example.com")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phone").value(newPhone));

        mvc.perform(auth(get("/api/customers/999999"), staff)).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("only admins can deactivate and reactivate; inactive customers drop out of the list")
    void activationIsAdminOnly() throws Exception {
        String staff = token(STAFF, STAFF_PASS);
        String admin = token(ADMIN, ADMIN_PASS);
        long id = create(admin, nextPhone());

        mvc.perform(auth(patch("/api/customers/" + id + "/deactivate"), staff)).andExpect(status().isForbidden());

        mvc.perform(auth(patch("/api/customers/" + id + "/deactivate"), admin)).andExpect(status().isNoContent());
        mvc.perform(auth(patch("/api/customers/" + id + "/deactivate"), admin)).andExpect(status().isBadRequest());
        mvc.perform(auth(get("/api/customers"), admin))
                .andExpect(jsonPath("$[?(@.id == " + id + ")]").doesNotExist());
        mvc.perform(auth(get("/api/customers/" + id), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));

        mvc.perform(auth(patch("/api/customers/" + id + "/activate"), staff)).andExpect(status().isForbidden());
        mvc.perform(auth(patch("/api/customers/" + id + "/activate"), admin)).andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("duplicate phone or email (any case) returns 409")
    void duplicatesRejected() throws Exception {
        String staff = token(STAFF, STAFF_PASS);
        String phone = nextPhone();
        create(staff, phone);

        mvc.perform(auth(post("/api/customers"), staff).content(body(phone, "other." + phone + "@example.com")))
                .andExpect(status().isConflict());
        mvc.perform(auth(post("/api/customers"), staff).content(body(nextPhone(), "C." + phone + "@EXAMPLE.com")))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("invalid input returns 400 with field errors")
    void validationErrors() throws Exception {
        String staff = token(STAFF, STAFF_PASS);
        mvc.perform(auth(post("/api/customers"), staff)
                        .content("{\"name\":\"\",\"phone\":\"123\",\"email\":\"not-an-email\",\"address\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.name").exists())
                .andExpect(jsonPath("$.fieldErrors.phone").exists())
                .andExpect(jsonPath("$.fieldErrors.email").exists())
                .andExpect(jsonPath("$.fieldErrors.address").exists());
    }

    @Test
    @DisplayName("database enforces unique phone and email even if the service check is bypassed")
    void uniqueConstraintsInSchema() {
        String phone = nextPhone();
        customers.saveAndFlush(entity(phone, "db." + phone + "@example.com"));

        assertThatThrownBy(() -> customers.saveAndFlush(entity(phone, "db2." + phone + "@example.com")))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> customers.saveAndFlush(entity(nextPhone(), "db." + phone + "@example.com")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private long create(String token, String phone) throws Exception {
        return read(mvc.perform(auth(post("/api/customers"), token).content(body(phone, "c." + phone + "@example.com")))
                .andExpect(status().isCreated())).path("id").asLong();
    }

    private String token(String email, String password) throws Exception {
        String credentials = json.createObjectNode().put("email", email).put("password", password).toString();
        return read(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(credentials))
                .andExpect(status().isOk())).path("accessToken").asString();
    }

    private static MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, String token) {
        return request.header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON);
    }

    private JsonNode read(org.springframework.test.web.servlet.ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private static String nextPhone() {
        return String.format("7%09d", SEQ.incrementAndGet());
    }

    private static String body(String phone, String email) {
        return "{\"name\":\"Test Customer\",\"phone\":\"" + phone + "\",\"email\":\"" + email
                + "\",\"address\":\"12 MG Road, Bengaluru\"}";
    }

    private static Customer entity(String phone, String email) {
        Customer c = new Customer();
        c.setName("Direct Insert");
        c.setPhone(phone);
        c.setEmail(email);
        c.setAddress("Somewhere");
        return c;
    }
}

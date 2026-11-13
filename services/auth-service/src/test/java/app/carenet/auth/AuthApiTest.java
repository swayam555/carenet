package app.carenet.auth;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "carenet.admin-password=admin-pass-123", "carenet.demo-users=true", "carenet.bcrypt-cost=4",
        "carenet.jwt-secret=test-secret-test-secret-test-secret-42", "carenet.login-attempts=3"})
@AutoConfigureMockMvc
class AuthApiTest {
    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;

    ResultActions post(String path, String body, String token) throws Exception {
        var r = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path).contentType(MediaType.APPLICATION_JSON).content(body);
        if (token != null) r.header("Authorization", "Bearer " + token);
        return mvc.perform(r);
    }

    String login(String email, String password) throws Exception {
        String body = post("/auth/login", "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password), null)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("token").asString();
    }

    String admin() throws Exception { return login("admin@carenet.local", "admin-pass-123"); }

    @Test
    void loginValidateAndMe() throws Exception {
        post("/auth/login", "{\"email\":\"  ADMIN@carenet.local \",\"password\":\"admin-pass-123\"}", null)
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.user.role").value("ADMIN"))
                .andExpect(jsonPath("$.user.lastLoginAt").exists())
                .andExpect(jsonPath("$.user.passwordHash").doesNotExist());
        String t = admin();
        mvc.perform(get("/auth/validate").header("Authorization", "Bearer " + t)).andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("admin@carenet.local")).andExpect(jsonPath("$.role").value("ADMIN"))
                .andExpect(jsonPath("$.userId").isNotEmpty());
        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + t)).andExpect(jsonPath("$.name").value("Administrator"));
    }

    @Test
    void badTokensAndWrongPasswords() throws Exception {
        mvc.perform(get("/auth/validate")).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error").value("unauthorized"));
        mvc.perform(get("/auth/validate").header("Authorization", "Bearer abc.def.ghi")).andExpect(status().isUnauthorized());
        String t = admin();
        String tampered = t.substring(0, t.length() - 3) + (t.endsWith("AAA") ? "BBB" : "AAA");
        mvc.perform(get("/auth/validate").header("Authorization", "Bearer " + tampered)).andExpect(status().isUnauthorized());
        post("/auth/login", "{\"email\":\"admin@carenet.local\",\"password\":\"nope-nope\"}", null)
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error").value("invalid_credentials"));
        post("/auth/login", "{\"email\":\"nobody@carenet.local\",\"password\":\"nope-nope\"}", null)
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.message").value("Email or password is incorrect"));
        post("/auth/login", "{\"email\":\"\",\"password\":\"\"}", null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.email").exists()).andExpect(jsonPath("$.fields.password").exists());
        post("/auth/login", "{not json", null).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("malformed_request"));
    }

    @Test
    void repeatedFailuresAreRateLimited() throws Exception {
        String email = "limit-" + UUID.randomUUID() + "@x.io";
        for (int i = 0; i < 3; i++)
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/auth/login").header("X-Forwarded-For", "10.9.9.9")
                    .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"" + email + "\",\"password\":\"wrong-pass\"}")).andExpect(status().isUnauthorized());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/auth/login").header("X-Forwarded-For", "10.9.9.9")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"" + email + "\",\"password\":\"wrong-pass\"}"))
                .andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After")).andExpect(jsonPath("$.error").value("too_many_attempts"));
        // a different client is not affected
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/auth/login").header("X-Forwarded-For", "10.1.1.1")
                .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"" + email + "\",\"password\":\"wrong-pass\"}")).andExpect(status().isUnauthorized());
    }

    @Test
    void registerCreatesViewOnlyAccounts() throws Exception {
        String email = "new-" + UUID.randomUUID() + "@clinic.in";
        post("/auth/register", "{\"name\":\"Kiran\",\"email\":\"" + email.toUpperCase() + "\",\"password\":\"long-enough-1\"}", null)
                .andExpect(status().isCreated()).andExpect(jsonPath("$.user.role").value("VIEWER")).andExpect(jsonPath("$.user.email").value(email))
                .andExpect(jsonPath("$.token").isNotEmpty());
        post("/auth/register", "{\"name\":\"Kiran\",\"email\":\"" + email + "\",\"password\":\"long-enough-1\"}", null)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.fields.email").exists());
        post("/auth/register", "{\"name\":\"\",\"email\":\"bad\",\"password\":\"short\"}", null)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.name").exists()).andExpect(jsonPath("$.fields.email").exists());
        post("/auth/register", "{\"name\":\"K\",\"email\":\"k" + UUID.randomUUID() + "@x.io\",\"password\":\"short\"}", null)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.password").value("Password must be at least 8 characters"));
        mvc.perform(get("/auth/config")).andExpect(jsonPath("$.openSignup").value(true));
    }

    @Test
    void adminManagesUsersAndChangesRevokeTokens() throws Exception {
        String admin = admin();
        String staff = login("staff@carenet.local", "carenet-demo");
        // non-admins can't manage users
        mvc.perform(get("/auth/users").header("Authorization", "Bearer " + staff)).andExpect(status().isForbidden());
        String email = "nurse-" + UUID.randomUUID() + "@carenet.local";
        String body = post("/auth/users", "{\"name\":\"Nurse Joy\",\"email\":\"" + email + "\",\"password\":\"nurse-pass-1\",\"role\":\"STAFF\"}", admin)
                .andExpect(status().isCreated()).andExpect(jsonPath("$.role").value("STAFF")).andReturn().getResponse().getContentAsString();
        String id = json.readTree(body).get("id").asString();
        post("/auth/users", "{\"name\":\"X\",\"email\":\"x@y.io\",\"password\":\"long-pass-1\",\"role\":\"GOD\"}", admin)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.role").exists());
        mvc.perform(get("/auth/users").header("Authorization", "Bearer " + admin)).andExpect(jsonPath("$[*].email", hasItem(email)));

        String nurse = login(email, "nurse-pass-1");
        mvc.perform(get("/auth/validate").header("Authorization", "Bearer " + nurse)).andExpect(jsonPath("$.role").value("STAFF"));
        // role change: old token stops validating
        mvc.perform(patch("/auth/users/" + id).header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"VIEWER\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("VIEWER"));
        mvc.perform(get("/auth/validate").header("Authorization", "Bearer " + nurse)).andExpect(status().isUnauthorized());
        // deactivate: can't log in
        mvc.perform(patch("/auth/users/" + id).header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
                .andExpect(jsonPath("$.active").value(false));
        post("/auth/login", "{\"email\":\"" + email + "\",\"password\":\"nurse-pass-1\"}", null)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value("account_disabled"));
        // admin password reset
        mvc.perform(patch("/auth/users/" + id).header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON).content("{\"active\":true,\"password\":\"reset-pass-9\"}"))
                .andExpect(status().isOk());
        login(email, "reset-pass-9");
        mvc.perform(patch("/auth/users/" + UUID.randomUUID()).header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void adminCannotLockThemselvesOut() throws Exception {
        String admin = admin();
        JsonNode me = json.readTree(mvc.perform(get("/auth/me").header("Authorization", "Bearer " + admin)).andReturn().getResponse().getContentAsString());
        mvc.perform(patch("/auth/users/" + me.get("id").asString()).header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"STAFF\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("cannot_demote_self"));
        mvc.perform(patch("/auth/users/" + me.get("id").asString()).header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
                .andExpect(status().isConflict());
    }

    @Test
    void passwordChangeIssuesNewTokenAndRevokesOld() throws Exception {
        String email = "pw-" + UUID.randomUUID() + "@x.io";
        String old = json.readTree(post("/auth/register", "{\"name\":\"P\",\"email\":\"" + email + "\",\"password\":\"first-pass-1\"}", null)
                .andReturn().getResponse().getContentAsString()).get("token").asString();
        mvc.perform(put("/auth/password").header("Authorization", "Bearer " + old).contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"wrong-one\",\"newPassword\":\"second-pass-2\"}")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.currentPassword").exists());
        String fresh = json.readTree(mvc.perform(put("/auth/password").header("Authorization", "Bearer " + old).contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"first-pass-1\",\"newPassword\":\"second-pass-2\"}")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).get("token").asString();
        mvc.perform(get("/auth/validate").header("Authorization", "Bearer " + old)).andExpect(status().isUnauthorized());
        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + old)).andExpect(status().isUnauthorized());
        mvc.perform(get("/auth/validate").header("Authorization", "Bearer " + fresh)).andExpect(status().isOk());
        login(email, "second-pass-2");
    }

    @Test
    void healthAndDocsArePublic() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/auth/v3/api-docs")).andExpect(status().isOk()).andExpect(jsonPath("$.paths['/auth/login']").exists());
    }
}

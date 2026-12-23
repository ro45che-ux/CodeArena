package com.platform.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.jayway.jsonpath.JsonPath;
import com.platform.backend.entity.User;
import com.platform.backend.repository.EmailCodeRepository;
import com.platform.backend.repository.SubmissionRepository;
import com.platform.backend.repository.UserRepository;
import com.platform.backend.service.EmailService;
import com.platform.backend.service.GoogleVerifier;

@SpringBootTest
@AutoConfigureMockMvc
class AuthFeaturesIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired SubmissionRepository submissions;
    @Autowired EmailCodeRepository codes;

    @MockitoBean EmailService email;
    @MockitoBean GoogleVerifier google;

    private final Map<String, String> inbox = new ConcurrentHashMap<>();

    @BeforeEach
    void setUp() {
        submissions.deleteAll();
        users.deleteAll();
        codes.deleteAll();
        inbox.clear();
        when(email.isEnabled()).thenReturn(true);
        when(google.clientId()).thenReturn("client-id");
        doAnswer(call -> {
            Matcher m = Pattern.compile("\\d{6}").matcher(call.getArgument(2, String.class));
            m.find();
            inbox.put(call.getArgument(0), m.group());
            return null;
        }).when(email).send(anyString(), anyString(), anyString());
    }

    private ResultActions call(String path, String json) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private String register(String address, String code) {
        return "{\"name\":\"Zed\",\"email\":\"" + address + "\",\"password\":\"password123\",\"code\":\"" + code + "\"}";
    }

    private static String login(String address, String password) {
        return "{\"email\":\"" + address + "\",\"password\":\"" + password + "\"}";
    }

    @Test
    void configReportsEnabledFeatures() throws Exception {
        mvc.perform(get("/auth/config"))
                .andExpect(jsonPath("$.emailCodes").value(true))
                .andExpect(jsonPath("$.googleClientId").value("client-id"));
    }

    @Test
    void signUpNeedsTheEmailedCode() throws Exception {
        call("/auth/register", register("z@example.com", "000000")).andExpect(status().isBadRequest());
        call("/auth/register/code", "{\"email\":\"z@example.com\"}").andExpect(status().isOk());
        call("/auth/register/code", "{\"email\":\"z@example.com\"}").andExpect(status().isTooManyRequests());
        call("/auth/register", register("z@example.com", inbox.get("z@example.com"))).andExpect(status().isOk());
    }

    @Test
    void codeDiesAfterFiveWrongGuesses() throws Exception {
        call("/auth/register/code", "{\"email\":\"g@example.com\"}").andExpect(status().isOk());
        String right = inbox.get("g@example.com");
        String wrong = right.equals("111111") ? "222222" : "111111";
        for (int i = 0; i < 5; i++) {
            call("/auth/register", register("g@example.com", wrong)).andExpect(status().isBadRequest());
        }
        call("/auth/register", register("g@example.com", right)).andExpect(status().isBadRequest());
    }

    @Test
    void passwordResetChangesPasswordAndEndsOldSessions() throws Exception {
        call("/auth/register/code", "{\"email\":\"r@example.com\"}");
        String body = call("/auth/register", register("r@example.com", inbox.get("r@example.com")))
                .andReturn().getResponse().getContentAsString();
        String oldToken = JsonPath.read(body, "$.token");
        inbox.clear();
        Thread.sleep(1100); // token times have one-second resolution

        call("/auth/password/forgot", "{\"email\":\"r@example.com\"}").andExpect(status().isOk());
        verify(email, timeout(3000).times(2)).send(eq("r@example.com"), anyString(), anyString());
        for (int i = 0; i < 100 && codes.findByEmailAndPurpose("r@example.com", "RESET").isEmpty(); i++) {
            Thread.sleep(50);
        }
        call("/auth/password/reset", "{\"email\":\"r@example.com\",\"password\":\"newpass456\",\"code\":\""
                + inbox.get("r@example.com") + "\"}").andExpect(status().isOk());

        call("/auth/login", login("r@example.com", "password123")).andExpect(status().isUnauthorized());
        call("/auth/login", login("r@example.com", "newpass456")).andExpect(status().isOk());
        mvc.perform(get("/submissions/progress").header("Authorization", "Bearer " + oldToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void forgotPasswordDoesNotRevealOrMailUnknownAddresses() throws Exception {
        call("/auth/password/forgot", "{\"email\":\"nobody@example.com\"}").andExpect(status().isOk());
        verify(email, never()).send(any(), any(), any());
    }

    @Test
    void fiveWrongPasswordsLockTheAddress() throws Exception {
        for (int i = 0; i < 5; i++) {
            call("/auth/login", login("lock@example.com", "wrong-pass1")).andExpect(status().isUnauthorized());
        }
        call("/auth/login", login("lock@example.com", "wrong-pass1")).andExpect(status().isTooManyRequests());
    }

    @Test
    void googleCreatesAnAccountOnce() throws Exception {
        when(google.verify("tok")).thenReturn(new GoogleVerifier.GoogleUser("New@Example.com", "New Person"));
        call("/auth/google", "{\"credential\":\"tok\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("New Person"));
        call("/auth/google", "{\"credential\":\"tok\"}").andExpect(status().isOk());
        assertEquals(1, users.count());
    }

    @Test
    void googleTakesAnUnverifiedAccountAwayFromWhoeverPreRegisteredIt() throws Exception {
        when(email.isEnabled()).thenReturn(false);
        call("/auth/register", register("victim@example.com", "")).andExpect(status().isOk());
        when(google.verify("tok")).thenReturn(new GoogleVerifier.GoogleUser("victim@example.com", "Victim"));
        call("/auth/google", "{\"credential\":\"tok\"}").andExpect(status().isOk());
        call("/auth/login", login("victim@example.com", "password123")).andExpect(status().isUnauthorized());
        User u = users.findByEmail("victim@example.com").orElseThrow();
        assertEquals(true, u.isEmailVerified());
    }
}

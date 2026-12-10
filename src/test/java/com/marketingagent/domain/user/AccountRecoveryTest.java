package com.marketingagent.domain.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketingagent.domain.ads.report.ReportMailer;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:recovery;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "naver.searchad.provider=stub"
})
@AutoConfigureMockMvc
class AccountRecoveryTest {

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper om;
    @Autowired private PasswordResetCodeRepository codes;
    @MockBean private ReportMailer mailer;

    @BeforeEach
    void mail() {
        when(mailer.configured()).thenReturn(true);
        clearInvocations(mailer);
    }

    private String register(String id, String recovery) throws Exception {
        String body = om.writeValueAsString(java.util.Map.of("email", id + "@marketing.local",
                "password", "pw-12345678", "companyName", "업체 " + id, "recoveryEmail", recovery));
        String res = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return "Bearer " + om.readTree(res).path("data").path("token").asText();
    }

    private void postJson(String url, String json, int expect) throws Exception {
        mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(json)).andExpect(status().is(expect));
    }

    @SuppressWarnings("unchecked")
    private String lastMailBody() {
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(mailer, org.mockito.Mockito.atLeastOnce()).send(any(List.class), anyString(), html.capture());
        return html.getValue();
    }

    @Test
    void 아이디_찾기는_복구_이메일로_아이디를_보낸다() throws Exception {
        register("findme", "Owner@Example.com");
        postJson("/api/auth/find-id", "{\"recoveryEmail\":\"owner@example.com\"}", 200);
        verify(mailer).send(eq(List.of("owner@example.com")), anyString(), anyString());
        assertThat(lastMailBody()).contains("findme").doesNotContain("@marketing.local");
    }

    @Test
    @SuppressWarnings("unchecked")
    void 없는_이메일도_같은_안내지만_메일은_안_보낸다() throws Exception {
        mvc.perform(post("/api/auth/find-id").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recoveryEmail\":\"nobody@example.com\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.message").value(AccountRecoveryService.SENT));
        verify(mailer, never()).send(any(List.class), anyString(), anyString());
    }

    @Test
    void 인증번호로_비밀번호를_바꾸고_번호는_한번만_쓴다() throws Exception {
        register("resetme", "reset@example.com");
        postJson("/api/auth/password-reset/request",
                "{\"email\":\"resetme@marketing.local\",\"recoveryEmail\":\"reset@example.com\"}", 200);
        Matcher m = Pattern.compile("letter-spacing:6px\">([0-9]{6})<").matcher(lastMailBody());
        assertThat(m.find()).isTrue();
        String code = m.group(1);

        String wrong = code.equals("000000") ? "111111" : "000000";
        postJson("/api/auth/password-reset/confirm",
                "{\"email\":\"resetme@marketing.local\",\"code\":\"" + wrong + "\",\"newPassword\":\"new-pass-123\"}", 400);
        postJson("/api/auth/password-reset/confirm",
                "{\"email\":\"resetme@marketing.local\",\"code\":\"" + code + "\",\"newPassword\":\"new-pass-123\"}", 200);
        postJson("/api/auth/login", "{\"email\":\"resetme@marketing.local\",\"password\":\"new-pass-123\"}", 200);
        postJson("/api/auth/login", "{\"email\":\"resetme@marketing.local\",\"password\":\"pw-12345678\"}", 401);
        postJson("/api/auth/password-reset/confirm",
                "{\"email\":\"resetme@marketing.local\",\"code\":\"" + code + "\",\"newPassword\":\"again-123456\"}", 400);
        assertThat(codes.findAll()).allMatch(c -> !c.getCodeHash().equals(code));
    }

    @Test
    @SuppressWarnings("unchecked")
    void 복구_이메일이_틀리면_인증번호를_보내지_않는다() throws Exception {
        register("wrongmail", "right@example.com");
        postJson("/api/auth/password-reset/request",
                "{\"email\":\"wrongmail@marketing.local\",\"recoveryEmail\":\"other@example.com\"}", 200);
        verify(mailer, never()).send(any(List.class), anyString(), anyString());
    }

    @Test
    void 다섯번_틀리면_맞는_번호도_막힌다() throws Exception {
        register("brute", "brute@example.com");
        postJson("/api/auth/password-reset/request",
                "{\"email\":\"brute@marketing.local\",\"recoveryEmail\":\"brute@example.com\"}", 200);
        Matcher m = Pattern.compile("letter-spacing:6px\">([0-9]{6})<").matcher(lastMailBody());
        assertThat(m.find()).isTrue();
        String code = m.group(1);
        String wrong = code.equals("000000") ? "111111" : "000000";
        for (int i = 0; i < 5; i++) {
            postJson("/api/auth/password-reset/confirm",
                    "{\"email\":\"brute@marketing.local\",\"code\":\"" + wrong + "\",\"newPassword\":\"new-pass-123\"}", 400);
        }
        postJson("/api/auth/password-reset/confirm",
                "{\"email\":\"brute@marketing.local\",\"code\":\"" + code + "\",\"newPassword\":\"new-pass-123\"}", 400);
    }

    @Test
    void 로그인한_본인은_비밀번호를_확인하고_복구_이메일을_바꾼다() throws Exception {
        String token = register("settings", "first@example.com");
        mvc.perform(put("/api/me/recovery-email").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"wrong-pass\",\"recoveryEmail\":\"new@example.com\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/me/recovery-email").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"pw-12345678\",\"recoveryEmail\":\"New@Example.com\"}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/me/recovery-email").header("Authorization", token))
                .andExpect(jsonPath("$.data.recoveryEmail").value("new@example.com"));
        mvc.perform(get("/api/me/recovery-email")).andExpect(status().is4xxClientError());
    }
}

package travelbuddy.authservice.controller;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import travelbuddy.authservice.config.SecurityConfig;
import travelbuddy.authservice.dto.AuthResponse;
import travelbuddy.authservice.dto.ChangePasswordRequest;
import travelbuddy.authservice.exception.EmailAlreadyExistsException;
import travelbuddy.authservice.exception.WrongPasswordException;
import travelbuddy.authservice.repository.CredentialRepository;
import travelbuddy.authservice.service.AuthService;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Web-layer component tests for {@link AuthController} verifying input validation,
 * security access rules, and exception status mapping via {@link MockMvc}.
 */
@WebMvcTest(AuthController.class)
@Import(SecurityConfig.class)
class AuthControllerTest {

  @Autowired
  private MockMvc mockMvc;

  @MockitoBean
  private AuthService authService;

  @MockitoBean
  private CredentialRepository credentialRepository;

  @ParameterizedTest
  @CsvSource({
      "'', 'validPass123'",
      "'not-an-email', 'validPass123'",
      "'alice@example.com', ''",
      "'alice@example.com', 'short'"
  })
  void register_rejectsInvalidPayloadsWithBadRequest(String email, String password) throws Exception {
    String json = String.format("{\"email\":\"%s\",\"password\":\"%s\"}", email, password);

    mockMvc.perform(post("/auth/register")
            .contentType(MediaType.APPLICATION_JSON)
            .content(json))
        .andExpect(status().isBadRequest());

    verifyNoInteractions(authService);
  }

  @ParameterizedTest
  @CsvSource({
      "'', 'secret'",
      "'not-an-email', 'secret'",
      "'alice@example.com', ''"
  })
  void login_rejectsBlankOrMalformedPayloadsWithBadRequest(String email, String password) throws Exception {
    String json = String.format("{\"email\":\"%s\",\"password\":\"%s\"}", email, password);

    mockMvc.perform(post("/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content(json))
        .andExpect(status().isBadRequest());

    verifyNoInteractions(authService);
  }

  @Test
  void register_returnsCreatedWhenValid() throws Exception {
    when(authService.register(any())).thenReturn(new AuthResponse("jwt-created"));

    mockMvc.perform(post("/auth/register")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"alice@example.com\",\"password\":\"strongPass123\"}"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.accessToken").value("jwt-created"));
  }

  @Test
  void register_returnsConflictWhenEmailAlreadyExists() throws Exception {
    when(authService.register(any()))
        .thenThrow(new EmailAlreadyExistsException("Email is already registered!"));

    mockMvc.perform(post("/auth/register")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"alice@example.com\",\"password\":\"strongPass123\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error").value("Conflict"));
  }

  @Test
  void login_returnsOkWithTokenWhenValid() throws Exception {
    when(authService.login(any())).thenReturn(new AuthResponse("jwt-login"));

    mockMvc.perform(post("/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"alice@example.com\",\"password\":\"strongPass123\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accessToken").value("jwt-login"));
  }

  @Test
  void login_returnsUnauthorizedOnBadCredentials() throws Exception {
    when(authService.login(any())).thenThrow(new BadCredentialsException("Bad credentials"));

    mockMvc.perform(post("/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"alice@example.com\",\"password\":\"wrongPass123\"}"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.error").value("Unauthorized"));
  }

  private static final String USER = "6f1c1d1e-0b5a-4a43-9a52-3d6d0f6a1b11";

  @Test
  void changePassword_answers204AndNamesTheUserFromTheGatewayHeader() throws Exception {
    mockMvc.perform(put("/auth/password")
            .header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"currentPassword\":\"old-password\",\"newPassword\":\"brand-new-pass\"}"))
        .andExpect(status().isNoContent());

    verify(authService).changePassword(eq(java.util.UUID.fromString(USER)), any(ChangePasswordRequest.class));
  }

  @ParameterizedTest
  @CsvSource({"'', 'brand-new-pass'", "'old-password', ''", "'old-password', 'short'"})
  void changePassword_rejectsBlankOrTooShortPasswords(String current, String next) throws Exception {
    mockMvc.perform(put("/auth/password")
            .header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON)
            .content(String.format("{\"currentPassword\":\"%s\",\"newPassword\":\"%s\"}", current, next)))
        .andExpect(status().isBadRequest());

    verifyNoInteractions(authService);
  }

  @Test
  void changePassword_answers400NotAnExpiredSessionForAWrongCurrentPassword() throws Exception {
    doThrow(new WrongPasswordException()).when(authService).changePassword(any(), any());

    mockMvc.perform(put("/auth/password")
            .header("X-User-Id", USER)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"currentPassword\":\"guess-guess\",\"newPassword\":\"brand-new-pass\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("Current password is incorrect."));
  }

  @Test
  void changePassword_needsTheGatewayHeader() throws Exception {
    mockMvc.perform(put("/auth/password")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"currentPassword\":\"old-password\",\"newPassword\":\"brand-new-pass\"}"))
        .andExpect(status().isBadRequest());

    verifyNoInteractions(authService);
  }
}

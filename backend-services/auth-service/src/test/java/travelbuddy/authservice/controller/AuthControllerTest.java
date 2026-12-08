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
import travelbuddy.authservice.exception.EmailAlreadyExistsException;
import travelbuddy.authservice.repository.CredentialRepository;
import travelbuddy.authservice.service.AuthService;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
}

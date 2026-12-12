package travelbuddy.authservice.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import travelbuddy.authservice.dto.AuthResponse;
import travelbuddy.authservice.dto.ChangePasswordRequest;
import travelbuddy.authservice.dto.LoginRequest;
import travelbuddy.authservice.dto.RegisterRequest;
import travelbuddy.authservice.exception.EmailAlreadyExistsException;
import travelbuddy.authservice.exception.WrongPasswordException;
import travelbuddy.authservice.mapper.CredentialMapper;
import travelbuddy.authservice.model.Credential;
import travelbuddy.authservice.repository.CredentialRepository;
import travelbuddy.authservice.util.JwtService;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link AuthService} covering BCrypt hashing, duplicate-email rejection,
 * and authentication failure propagation.
 */
@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

  @Mock
  private CredentialRepository repository;

  @Mock
  private AuthenticationManager authenticationManager;

  @Mock
  private JwtService jwtService;

  private PasswordEncoder passwordEncoder;
  private AuthService authService;

  @BeforeEach
  void setUp() {
    passwordEncoder = new BCryptPasswordEncoder();
    authService = new AuthService(
        repository,
        passwordEncoder,
        new CredentialMapper(),
        authenticationManager,
        jwtService
    );
  }

  @Test
  void register_hashesPasswordAndReturnsTokenForNewEmail() {
    RegisterRequest request = new RegisterRequest("alice@example.com", "strongPass123");
    when(repository.findByEmail("alice@example.com")).thenReturn(Optional.empty());
    when(repository.save(any(Credential.class))).thenAnswer(inv -> {
      Credential c = inv.getArgument(0);
      c.setId(UUID.randomUUID());
      return c;
    });
    when(jwtService.generateToken(any(Credential.class))).thenReturn("signed.jwt.token");

    AuthResponse response = authService.register(request);

    ArgumentCaptor<Credential> savedCaptor = ArgumentCaptor.forClass(Credential.class);
    verify(repository).save(savedCaptor.capture());
    Credential saved = savedCaptor.getValue();

    assertEquals("alice@example.com", saved.getEmail());
    assertNotEquals("strongPass123", saved.getPasswordHash());
    assertTrue(saved.getPasswordHash().startsWith("$2"));
    assertTrue(passwordEncoder.matches("strongPass123", saved.getPasswordHash()));
    assertEquals("signed.jwt.token", response.getAccessToken());
  }

  @Test
  void register_throwsConflictAndNeverSavesOnDuplicateEmail() {
    Credential existing = new Credential();
    existing.setEmail("alice@example.com");
    when(repository.findByEmail("alice@example.com")).thenReturn(Optional.of(existing));

    assertThrows(EmailAlreadyExistsException.class,
        () -> authService.register(new RegisterRequest("alice@example.com", "strongPass123")));

    verify(repository, never()).save(any());
    verifyNoInteractions(jwtService);
  }

  @Test
  void login_returnsTokenOnValidCredentials() {
    Credential stored = new Credential();
    stored.setId(UUID.randomUUID());
    stored.setEmail("alice@example.com");
    when(repository.findByEmail("alice@example.com")).thenReturn(Optional.of(stored));
    when(jwtService.generateToken(stored)).thenReturn("login.jwt.token");

    AuthResponse response = authService.login(new LoginRequest("alice@example.com", "strongPass123"));

    verify(authenticationManager).authenticate(any(UsernamePasswordAuthenticationToken.class));
    assertEquals("login.jwt.token", response.getAccessToken());
  }

  @Test
  void login_propagatesBadCredentialsAndNeverGeneratesToken() {
    when(authenticationManager.authenticate(any(UsernamePasswordAuthenticationToken.class)))
        .thenThrow(new BadCredentialsException("Bad credentials"));

    assertThrows(BadCredentialsException.class,
        () -> authService.login(new LoginRequest("alice@example.com", "wrong")));

    verifyNoInteractions(jwtService);
  }

  @Test
  void login_throwsBadCredentialsWhenCredentialMissingAfterAuthentication() {
    when(repository.findByEmail("ghost@example.com")).thenReturn(Optional.empty());

    assertThrows(BadCredentialsException.class,
        () -> authService.login(new LoginRequest("ghost@example.com", "pass")));

    verify(authenticationManager).authenticate(any(UsernamePasswordAuthenticationToken.class));
    verifyNoInteractions(jwtService);
  }

  @Test
  void changePassword_savesAHashOfTheNewPasswordWhenTheCurrentOneMatches() {
    UUID id = UUID.randomUUID();
    Credential stored = new Credential();
    stored.setId(id);
    stored.setPasswordHash(passwordEncoder.encode("old-password"));
    when(repository.findById(id)).thenReturn(Optional.of(stored));

    authService.changePassword(id, new ChangePasswordRequest("old-password", "brand-new-pass"));

    ArgumentCaptor<Credential> saved = ArgumentCaptor.forClass(Credential.class);
    verify(repository).save(saved.capture());
    assertTrue(passwordEncoder.matches("brand-new-pass", saved.getValue().getPasswordHash()));
    assertNotEquals("brand-new-pass", saved.getValue().getPasswordHash());
  }

  @Test
  void changePassword_refusesAWrongCurrentPasswordAndChangesNothing() {
    UUID id = UUID.randomUUID();
    Credential stored = new Credential();
    stored.setId(id);
    String hash = passwordEncoder.encode("old-password");
    stored.setPasswordHash(hash);
    when(repository.findById(id)).thenReturn(Optional.of(stored));

    assertThrows(WrongPasswordException.class,
        () -> authService.changePassword(id, new ChangePasswordRequest("guess", "brand-new-pass")));

    verify(repository, never()).save(any());
    assertEquals(hash, stored.getPasswordHash());
  }

  @Test
  void changePassword_refusesAnAccountThatNoLongerExists() {
    UUID id = UUID.randomUUID();
    when(repository.findById(id)).thenReturn(Optional.empty());

    assertThrows(BadCredentialsException.class,
        () -> authService.changePassword(id, new ChangePasswordRequest("old-password", "brand-new-pass")));

    verify(repository, never()).save(any());
  }
}

package io.phasetwo.service.util;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.ForbiddenException;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Unit tests for the delegated-admin outbound-target (SSRF) deny-list. No server required. */
public class OutboundTargetsTest {

  private static final Set<String> HTTP = Set.of("http", "https");

  @Test
  void rejectsLoopback() {
    assertThrows(
        ForbiddenException.class,
        () -> OutboundTargets.requirePublicTarget("http://127.0.0.1/x", HTTP));
    assertThrows(
        ForbiddenException.class,
        () -> OutboundTargets.requirePublicTarget("https://localhost/x", HTTP));
    assertThrows(
        ForbiddenException.class,
        () -> OutboundTargets.requirePublicTarget("http://[::1]/x", HTTP));
  }

  @Test
  void rejectsPrivateRanges() {
    assertThrows(
        ForbiddenException.class,
        () -> OutboundTargets.requirePublicTarget("http://10.1.2.3/x", HTTP));
    assertThrows(
        ForbiddenException.class,
        () -> OutboundTargets.requirePublicTarget("http://172.16.9.9/x", HTTP));
    assertThrows(
        ForbiddenException.class,
        () -> OutboundTargets.requirePublicTarget("http://192.168.0.5/x", HTTP));
  }

  @Test
  void rejectsLinkLocalAndMetadata() {
    // The cloud instance-metadata endpoint lives in the link-local range.
    assertThrows(
        ForbiddenException.class,
        () -> OutboundTargets.requirePublicTarget("http://169.254.169.254/latest/meta-data", HTTP));
  }

  @Test
  void rejectsCarrierGradeNat() {
    assertThrows(
        ForbiddenException.class,
        () -> OutboundTargets.requirePublicTarget("http://100.64.0.1/x", HTTP));
  }

  @Test
  void rejectsDisallowedScheme() {
    assertThrows(
        ForbiddenException.class,
        () -> OutboundTargets.requirePublicTarget("ftp://8.8.8.8/x", HTTP));
    // An ldap target is not acceptable where only http/https is allowed.
    assertThrows(
        ForbiddenException.class,
        () -> OutboundTargets.requirePublicTarget("ldap://8.8.8.8/x", HTTP));
  }

  @Test
  void rejectsMalformedOrEmpty() {
    assertThrows(BadRequestException.class, () -> OutboundTargets.requirePublicTarget("", HTTP));
    assertThrows(
        BadRequestException.class, () -> OutboundTargets.requirePublicTarget("http://", HTTP));
  }

  @Test
  void allowsPublicAddress() {
    // A public literal IP needs no DNS and must pass.
    assertDoesNotThrow(() -> OutboundTargets.requirePublicTarget("http://8.8.8.8/x", HTTP));
  }

  @Test
  void ldapLoopbackRejectedForLdapScheme() {
    assertThrows(
        ForbiddenException.class,
        () -> OutboundTargets.requirePublicTarget("ldap://127.0.0.1:1", Set.of("ldap", "ldaps")));
  }
}

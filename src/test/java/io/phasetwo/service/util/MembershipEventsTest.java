package io.phasetwo.service.util;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.keycloak.models.KeycloakSession;

class MembershipEventsTest {

  private final KeycloakSession session = sessionWithAttributes();

  @Test
  void nestedCallsStaySuppressedUntilTheOutermostEnds() {
    MembershipEvents.runSuppressed(
        session,
        () -> {
          MembershipEvents.runSuppressed(
              session, () -> assertThat(MembershipEvents.isSuppressed(session), is(true)));
          assertThat(MembershipEvents.isSuppressed(session), is(true));
        });

    assertThat(MembershipEvents.isSuppressed(session), is(false));
  }

  @Test
  void suppressionEndsWhenTheTaskFails() {
    Runnable failing =
        () -> {
          throw new IllegalStateException("expected");
        };

    assertThrows(
        IllegalStateException.class, () -> MembershipEvents.runSuppressed(session, failing));

    assertThat(MembershipEvents.isSuppressed(session), is(false));
  }

  private static KeycloakSession sessionWithAttributes() {
    Map<String, Object> attributes = new HashMap<>();
    return (KeycloakSession)
        Proxy.newProxyInstance(
            KeycloakSession.class.getClassLoader(),
            new Class<?>[] {KeycloakSession.class},
            (proxy, method, args) ->
                switch (method.getName()) {
                  case "getAttribute" -> attributes.get((String) args[0]);
                  case "setAttribute" -> {
                    attributes.put((String) args[0], args[1]);
                    yield null;
                  }
                  case "removeAttribute" -> attributes.remove((String) args[0]);
                  default -> throw new UnsupportedOperationException(method.getName());
                });
  }
}

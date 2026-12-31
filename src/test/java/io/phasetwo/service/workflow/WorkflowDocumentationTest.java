package io.phasetwo.service.workflow;

import static io.phasetwo.service.Helpers.createUserWithCredentials;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.representations.idm.UserRepresentation;

/** Loads every YAML example in {@code docs/workflows.md}. */
class WorkflowDocumentationTest extends AbstractWorkflowTest {

  private static final Pattern YAML = Pattern.compile("(?ms)^```yaml\\n(.*?)^```$");

  @Test
  void everyExampleIsAccepted() throws IOException {
    List<String> examples = examples();
    assertThat(examples, hasSize(greaterThan(5)));

    examples.forEach(this::createWorkflow);
  }

  @Test
  void loggingInStartsTheRecipeForInactiveUsers() throws IOException {
    UserRepresentation user = createUserWithCredentials(keycloak, realm, "jane", "pass", "j@x.org");
    user.setFirstName("Jane");
    user.setLastName("Doe");
    keycloak.realm(realm).users().get(user.getId()).update(user);
    String name = "Remove inactive users from organizations";
    createWorkflow(
        examples().stream().filter(yaml -> yaml.contains(name)).findFirst().orElseThrow());
    assertThat(scheduledWorkflows(user.getId()).isEmpty(), is(true));

    for (int i = 0; i < 2; i++) {
      try (Keycloak login =
          Keycloak.getInstance(container.getAuthServerUrl(), realm, "jane", "pass", "admin-cli")) {
        login.tokenManager().getAccessToken();
      }
      assertThat(scheduledWorkflows(user.getId()), contains(name));
    }
  }

  private static List<String> examples() throws IOException {
    return YAML.matcher(Files.readString(Path.of("docs/workflows.md")))
        .results()
        .map(example -> example.group(1))
        .toList();
  }
}

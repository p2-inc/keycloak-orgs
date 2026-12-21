import { testRealmLoginUri } from "../../fixtures/uri";
import { unverifiedIdpUser, user1 } from "../../fixtures/users";

// A signed-in user comes back with a higher acr_values (step-up) and a login_hint for another user,
// while the login page is bypassed and setUserInContext is on. Home IdP discovery runs with the
// hinted username after the cookie authenticator has already selected the signed-in user. Keycloak
// may ask for a password or refuse the other user on the login form, but must not fail the request.
describe('Step-up with a login_hint for a different user when the login page is bypassed and setUserInContext is on', () => {
    it('shows the login form instead of an error page', () => {
        cy.visit(testRealmLoginUri);
        cy.get('#username').type(unverifiedIdpUser.username);
        cy.get('#kc-login').click();
        cy.get('#password').type(unverifiedIdpUser.password);
        cy.get('#kc-login').click();
        cy.contains('Personal');

        cy.visit(testRealmLoginUri.concat('&acr_values=2&login_hint=', encodeURIComponent(user1.email)));

        cy.get('#kc-error-message').should('not.exist');
        cy.get('#kc-login').should('exist');
    })
});

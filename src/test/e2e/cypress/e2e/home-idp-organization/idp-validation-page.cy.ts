import { testRealmLoginUri } from "../../fixtures/uri";
import { idpUser } from "../../fixtures/users";

const loginThroughThirdIdp = () => {
    cy.visit(testRealmLoginUri.concat('&kc_idp_hint=third-oidc'));
    cy.url().should('contain', 'third-external-idp');
    cy.get('#username').type(idpUser.username);
    cy.get('#password').type(idpUser.password);
    cy.get('#kc-login').click();
};

describe('IdP validation in the post-login flow', () => {
    it('shows the validation result for a pending IdP and does not log the user in', () => {
        loginThroughThirdIdp();

        cy.get('#kc-validation-message').should('contain', 'You logged in as');
        cy.contains('Successful Identity Provider Validation!');

        // reloading the validation page must not complete the login either
        cy.reload();
        cy.url().should('not.contain', '/account');

        // no session was created in the test realm
        cy.visit(testRealmLoginUri);
        cy.get('#username').should('exist');
    })

    it('once validated, the IdP logs the user in normally', () => {
        loginThroughThirdIdp();
        cy.url().should('contain', 'test-realm/account');
        cy.contains('Personal');
    })
});

import { loginUriSelectAccount, tokenUri, testRealmLoginUri } from "../../fixtures/uri";
import { user1, user2, user3, idpUser } from "../../fixtures/users";
import { getRealmOrganizations, org1Name, org2Name } from "../../utils/organizations";

describe('user login via home idp provider', () => {
    it('user which doesnt exists in the realm should receive an error ', () => {
        cy.visit(testRealmLoginUri);
        cy.get('#username').type(user2.username);
        cy.get('#kc-login').click();

        cy.get('#kc-error-message').should('exist');
        cy.contains('Invalid');
    })

    it('user which doesnt have a domain associated to an organization but exists in the realm should login via username + password ', () => {
        cy.visit(testRealmLoginUri);
        cy.get('#username').type(user1.username);
        cy.get('#kc-login').click();
        cy.get('#password').type(user1.password);
        cy.get('#kc-login').click();

        cy.contains('Personal');
    })

    it('user which has an attribute which links him to an IDP should login via idp SSO when the IDP is linked to the attribute ', () => {
        cy.visit(testRealmLoginUri);
        cy.get('#username').type(idpUser.email);
        cy.get('#kc-login').click();
        cy.url().should('contain', 'external-idp');
        cy.get('#username').should('be.visible').type(idpUser.username);
        cy.get('#password').should('be.visible').type(idpUser.password);
        cy.get('#kc-login').click();

        cy.url().should('contain', 'test-realm');
        cy.contains('Account already exists');
        cy.get("#linkAccount").click();
        cy.contains('Authenticate to link your account with oidc-idp');
        cy.get('#password').should('be.visible').type(idpUser.password);
        cy.get('#kc-login').click();
        cy.contains('Personal');

        cy.get('[data-testid="options-toggle"]').click();
        cy.get('[data-testid="options"]')
            .contains('button', 'Sign out')
            .click()
        // wait for the sign-out redirects to finish, so they cannot replace the next page mid-test
        cy.location('pathname').should('contain', '/protocol/openid-connect/auth');
        cy.get('#kc-login').should('be.visible');

        cy.clearCookies()

        cy.visit(testRealmLoginUri);
        cy.get('#username').type(idpUser.email);
        cy.get('#kc-login').click();
        cy.url().should('contain', 'external-idp');
        cy.get('#username').should('be.visible').type(idpUser.username);
        cy.get('#password').should('be.visible').type(idpUser.password);
        cy.get('#kc-login').click();
        cy.url().should('contain', 'test-realm');
        cy.contains('Personal');
    })
});

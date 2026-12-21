import { testRealmLoginUri } from "../../fixtures/uri";
import { user1 } from "../../fixtures/users";

describe('Reauthenticating with home IdP discovery when setUserInContext is on (default)', () => {
    it('keeps the signed-in user selected and asks only for that user\'s password', () => {
        cy.visit(testRealmLoginUri);
        cy.get('#username').type(user1.username);
        cy.get('#kc-login').click();
        cy.get('#password').type(user1.password);
        cy.get('#kc-login').click();
        cy.contains('Personal');

        cy.visit(testRealmLoginUri.concat('&prompt=login'));
        // the username cannot be changed during re-authentication
        cy.get('#username').should('not.exist');
        cy.get('#kc-login').click();

        cy.get('#kc-attempted-username').should('have.value', user1.username);
        cy.get('#password').type(user1.password);
        cy.get('#kc-login').click();

        cy.contains('Personal');
    })
});

import { testRealmLoginUri } from "../../fixtures/uri";
import { User, user1 } from "../../fixtures/users";

const user3: User = { username: "user-3", password: "user-3" } as User;

const loginWithUsernameNote = (user: User) => {
    cy.get('#username').clear().type(user.username);
    cy.get('#kc-login').click();
    cy.get('#kc-attempted-username').should('have.value', user.username);
    cy.get('#password').type(user.password);
    cy.get('#kc-login').click();
};

const differentUserError = 'already authenticated as different user';

describe('UsernameNoteAuthenticator with setUserInContext=true', () => {
    it('selects the entered user and continues to that user\'s password step', () => {
        cy.visit(testRealmLoginUri);
        loginWithUsernameNote(user1);
        cy.contains('Personal');
    })

    it('a second user can sign in after the first one signed out', () => {
        cy.visit(testRealmLoginUri);
        loginWithUsernameNote(user3);
        cy.contains('Personal');
    })

    it('during re-authentication, a different existing user is refused and the signed-in user is kept', () => {
        cy.visit(testRealmLoginUri);
        loginWithUsernameNote(user1);
        cy.contains('Personal');

        cy.visit(testRealmLoginUri.concat('&prompt=login'));
        cy.get('#username').clear().type(user3.username);
        cy.get('#kc-login').click();

        cy.contains(differentUserError);
        cy.get('#password').should('not.exist');

        // the signed-in user can still re-authenticate
        loginWithUsernameNote(user1);
        cy.contains('Personal');
    })

    it('during re-authentication, an unknown username gets the same response (no user enumeration)', () => {
        cy.visit(testRealmLoginUri);
        loginWithUsernameNote(user1);
        cy.contains('Personal');

        cy.visit(testRealmLoginUri.concat('&prompt=login'));
        cy.get('#username').clear().type('no-such-user');
        cy.get('#kc-login').click();

        cy.contains(differentUserError);
        cy.get('#password').should('not.exist');
    })

    it('during re-authentication, the signed-in user continues to the password step', () => {
        cy.visit(testRealmLoginUri);
        loginWithUsernameNote(user1);
        cy.contains('Personal');

        cy.visit(testRealmLoginUri.concat('&prompt=login'));
        loginWithUsernameNote(user1);
        cy.contains('Personal');
    })
});

import { orgsUri, testRealmLoginUri, tokenUri } from "../../fixtures/uri";
import { user1 } from "../../fixtures/users";

const createPortalLink = () =>
    cy.request({
        method: 'POST',
        url: tokenUri,
        form: true,
        body: { client_id: 'admin-cli', grant_type: 'password', username: 'admin', password: 'admin' },
    }).then(tokenResponse => {
        const headers = { Authorization: 'Bearer '.concat(tokenResponse.body.access_token) };
        return cy.request({ method: 'GET', url: orgsUri, headers })
            .then(orgs => {
                const org = orgs.body.find((o: { name: string }) => o.name === 'org-home');
                return cy.request({
                    method: 'POST',
                    url: orgsUri.concat('/', org.id, '/portal-link'),
                    headers,
                    form: true,
                    body: { baseUri: Cypress.config('baseUrl') },
                });
            })
            .then(res => {
                expect(res.status).to.eq(200);
                return res.body as { user: string, link: string, redirect: string };
            });
    });

describe('Organization portal link', () => {
    it('signs in the organization admin and continues to the wizard', () => {
        createPortalLink().then(portalLink => {
            cy.visit(portalLink.link, { failOnStatusCode: false });
            cy.url().should('contain', '/realms/test-realm/wizard');
            cy.url().should('contain', 'code=');
        });
    })

    it('does not mix users when the browser is already signed in as someone else', () => {
        cy.visit(testRealmLoginUri);
        cy.get('#username').type(user1.username);
        cy.get('#kc-login').click();
        cy.get('#password').type(user1.password);
        cy.get('#kc-login').click();
        cy.contains('Personal');

        createPortalLink().then(portalLink => {
            cy.visit(portalLink.link, { failOnStatusCode: false });
            // the link is refused instead of switching the signed-in user to the organization admin
            cy.contains("You are already authenticated as different user 'user-1'");
            cy.url().should('not.contain', '/wizard');
        });

        // the existing session is untouched: still signed in, no login form
        cy.visit(testRealmLoginUri);
        cy.contains('Personal');
    })
});

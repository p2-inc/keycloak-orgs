import { testRealmLoginUri } from "../../fixtures/uri";

// The organization's domain is stored as "münchen.de": "u" followed by a combining
// diaeresis. The composed and punycode spellings name the same domain.
const spellings = [
  { name: 'stored (decomposed)', domain: 'münchen.de' },
  { name: 'composed', domain: 'münchen.de' },
  { name: 'punycode', domain: 'xn--mnchen-3ya.de' },
];

describe('home idp discovery for a domain stored in decomposed unicode form', () => {
  it('user with an unrelated domain is not forwarded to the organization idp', () => {
    cy.visit(testRealmLoginUri);
    cy.get('#username').type('someone@unrelated.example');
    cy.get('#kc-login').click();

    cy.url().should('contain', 'test-realm');
    cy.get('#kc-error-message').should('exist');
  })

  spellings.forEach(({ name, domain }) => {
    it(`user with the ${name} spelling of the domain is forwarded to the organization idp`, () => {
      cy.visit(testRealmLoginUri);
      cy.get('#username').type(`someone@${domain}`);
      cy.get('#kc-login').click();

      cy.url().should('contain', 'external-idp');
    })
  });
});

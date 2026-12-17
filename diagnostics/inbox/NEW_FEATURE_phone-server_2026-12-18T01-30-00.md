# Research Cycle 51 - 2026-12-18T01:30:00
Project: phone-server

## Rapid Scan (Identity/Auth/Access focus - fresh area)
- OAuth 2.1 (PKCE, PAR, RAR, DPoP, CIBA, Device Code)
- OpenID Connect (Core, Discovery, Dynamic Reg, Session, Federation)
- FIDO2/WebAuthn (Passkeys, CTAP2, Resident Keys, PRF, HMAC)
- SCIM 2.0 (Provisioning, Groups, Filters, Bulk, Lifecycle)
- SAML 2.0 (SSO, Assertions, Metadata, IdP/SP, ECP)
- LDAP/AD (Bind, Search, Referrals, SASL, StartTLS)
- OIDC Federation (Trust chains, Entity statements, Metadata policy)
- Passkey/Platform Auth (Apple/Google/Microsoft, Sync, Recovery)

## Discovered Features
1. **OAuth 2.1** - PKCE required, PAR, RAR, DPoP, CIBA, device authorization
2. **OpenID Connect** - Identity layer, discovery, dynamic client reg, session mgmt
3. **FIDO2/WebAuthn** - Passkeys, CTAP2, resident keys, PRF extension, hmac-secret
4. **SCIM 2.0** - Automated provisioning, groups, filters, bulk ops, lifecycle
5. **SAML 2.0** - Enterprise SSO, assertions, metadata, IdP/SP, ECP profile
6. **LDAP/AD** - Directory integration, bind/search, referrals, SASL, StartTLS
7. **OIDC Federation** - OpenID federation, trust chains, entity statements, policy
8. **Passkey/Platform Auth** - Platform authenticators, cloud sync, recovery

## Assessment
| Feature | What it Solves | Integration Cost | Risk | Decision |
|---------|---------------|------------------|------|----------|
| OAuth 2.1 | Modern OAuth security | Low (lib) | None | ADOPT - for module auth |
| OpenID Connect | Identity on OAuth | Low (lib) | None | ADOPT - for identity |
| FIDO2/WebAuthn | Passwordless, passkeys | Medium (lib) | Low | ADOPT - for device auth |
| SCIM 2.0 | User provisioning | Medium (server) | Low | ADOPT - for enterprise |
| SAML 2.0 | Enterprise SSO | Medium (lib) | Low | ADOPT - for enterprise |
| LDAP/AD | Directory integration | Low (lib) | None | ADOPT - for on-prem |
| OIDC Federation | Cross-domain identity | High (complex) | Medium | DEFER - 1.2 |
| Passkey/Platform | Platform passkeys | Low (API) | None | ADOPT - for user auth |

## Adopted (7): OAuth 2.1, OpenID Connect, FIDO2/WebAuthn, SCIM 2.0, SAML 2.0, LDAP/AD, Passkey/Platform Auth
## Deferred (1): OIDC Federation (1.2)
## Archived (0)

## Specs for Implementation
- OAuth 2.1 module auth: specs/oauth21-auth.md
- OIDC identity: specs/oidc-identity.md
- FIDO2 passkeys: specs/fido2-passkeys.md
- SCIM provisioning: specs/scim-provisioning.md
- SAML SSO: specs/saml-sso.md
- LDAP/AD integration: specs/ldap-ad.md
- Passkey platform auth: specs/passkey-platform.md

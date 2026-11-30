# Security

Use GitHub's private vulnerability reporting on the CCTS Security tab when available. Otherwise contact the maintainer at `df@dfder.tw`. Include the revision, affected component, and a minimal description. Keep credentials, internal identifiers, and customer data out of reports. [CCTS Security](https://github.com/DF-wu/CCTS/security)

The Compose example uses loopback ports and disposable credentials. In shared environments, restrict API access behind an authenticated TLS endpoint, scope broker and database credentials, and keep the reset endpoint disabled. CCTS trusts configured Pact Broker evidence and authorized event publishers. [Operational requirements](doc/operations.md)

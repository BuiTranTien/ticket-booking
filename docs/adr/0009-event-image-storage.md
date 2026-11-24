---
status: accepted
---

# Store Event images locally by default, on Cloudinary when configured

Accepted on 2026-11-23 for roadmap items 1 and 4. Organizers upload an Event image through the backend, which accepts JPEG, PNG or WebP up to 5 MB and hands it to an image store. The store is picked once, at startup: with no `CLOUDINARY_URL` it writes files to a Docker volume that nginx serves under `/images/`; with `CLOUDINARY_URL` set it uploads to Cloudinary. The Event records the URL the store returns.

Local storage is the default so `docker compose up`, the tests and the demo need no third-party account, no secret and no network, as with PostgreSQL and Mailpit. Cloudinary is there for a public deployment. We rejected signed direct uploads from the browser to Cloudinary: they spare the server the bytes but move type and size checks out of our hands and cannot run in tests.

Switching stores does not migrate images: earlier uploads keep their URLs. `CLOUDINARY_URL` carries an API secret, so it is only ever set through the environment and never committed. The seeded Events' images ship with the frontend.

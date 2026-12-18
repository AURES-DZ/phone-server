# Alpine package guide

Run Linux tools beyond the built-in modules using the Alpine environment
managed by Phone Server.

- Web guide (video + steps): https://mecheri-abdellatif-dz.github.io/phone-server/guides/alpine-packages/
- Arabic: https://mecheri-abdellatif-dz.github.io/phone-server/ar/guides/alpine-packages/
- In-app: Dashboard -> Terminal/Alpine opens the managed Alpine shell.
  Packages install into the Phone Server Alpine rootfs; user data under the
  app's own directories is preserved across updates (see the module's
  clear-data vs update distinction in the dashboard before removing anything).

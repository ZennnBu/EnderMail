# EnderMail

A standalone Paper plugin for a parcel-style mailbox system.

## Target
- Paper 1.21.11
- Java 25
- No Vault, EssentialsX, Citizens, ProtocolLib, or other runtime dependencies
- YAML persistence for parcels and the built-in wallet

## Current features
- 54-slot EnderMail inbox GUI with sealed parcel items
- Send parcels to online players with a configurable postage charge
- Built-in Coins wallet and player-to-player transfers
- Parcel data and balances persist in the plugin data folder
- Optional Enderman mail carrier with a red leather cap; it uses Paper's pathfinder to walk toward the recipient
- Configurable message length, inbox capacity, postage and carrier movement

## Commands
- `/mail` or `/mail inbox` — open your inbox
- `/mail send <player> <message>` — send a parcel
- `/mail balance` — check your Coins
- `/mail pay <player> <amount>` — transfer Coins
- `/mail help` — show commands

## Build
Run the **EnderMail Build** workflow manually from the GitHub Actions tab. The resulting JAR is uploaded as a workflow artifact.

## Data
The plugin creates `config.yml`, `mail.yml`, and `balances.yml` in its data folder.

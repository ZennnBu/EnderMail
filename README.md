# EnderMail

Standalone Paper plugin targeting Paper 1.21.11 and Java 25. No runtime dependencies such as Vault, EssentialsX, Citizens, DecentHolograms, or ProtocolLib.

## Features
- Inbox GUI and parcel claim flow.
- Message parcels and item parcels composed through a 54-slot GUI (45 attachment slots).
- Item attachments are stored with the parcel and delivered when claimed; collection checks inventory capacity first.
- Optional Enderman carrier with pathfinder movement.
- Physical barrel BlockDisplay, click hitbox, and built-in floating recipient-name hologram.
- Built-in Coins wallet, postage, transfers, and admin balance tools.
- Sent, archive, and unread parcel views.
- Player mail block/unblock and report commands.
- Placeable personal barrel mailbox protected by owner checks.
- YAML persistence for parcels, balances, block lists, reports, and archive history.

## Player commands
- `/em` or `/em inbox` — open inbox
- `/em send <player> <message>` — send a text parcel
- `/em compose <player> [message]` — open item parcel composer
- `/em sent` — sent parcel history
- `/em archive` — claimed parcel history
- `/em unread` — unread parcels
- `/em balance` — check wallet
- `/em pay <player> <amount>` — transfer Coins
- `/em mailbox place` — place a personal mailbox while looking at a solid block
- `/em block <player>` / `/em unblock <player>` — manage blocked senders
- `/em report <player> <reason>` — report mail abuse

Legacy aliases: `/mail`, `/endermail`, `/mailbox`.

## Admin commands
Requires `endermail.admin` (OP by default):
- `/em reload`
- `/em give <player> <amount>`
- `/em set <player> <amount>`
- `/em check <player>`
- `/em clear <player>`

## Configuration
Postage, per-item-stack parcel fee, inbox capacity, message length, carrier settings, and hologram format are configurable in `config.yml`.

## Build
Run the **EnderMail Build** workflow manually from GitHub Actions. The workflow uploads the JAR as an artifact. Build has not been run for the current feature batch yet.

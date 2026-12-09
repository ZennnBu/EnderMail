package com.zennbu.endermail;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.block.BlockFace;
import org.bukkit.block.TileState;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Enderman;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.security.SecureRandom;

public final class EnderMailPlugin extends JavaPlugin implements Listener, CommandExecutor {
    private static final String GUI_TITLE = ChatColor.DARK_PURPLE + "EnderMail " + ChatColor.GRAY + "• Inbox";
    private File mailFile;
    private File balanceFile;
    private YamlConfiguration mailData;
    private YamlConfiguration balanceData;
    private NamespacedKey mailIdKey;
    private NamespacedKey parcelEntityKey;
    private NamespacedKey mailboxOwnerKey;
    private NamespacedKey selectRecipientKey;
    private final Map<UUID, String> selectedRecipients = new HashMap<>();
    private final Map<UUID, Integer> playerSelectPages = new HashMap<>();
    private final Map<UUID, Boolean> pendingMessageInput = new HashMap<>();
    private final Map<UUID, String> pendingParcelPin = new HashMap<>();
    private static final SecureRandom PIN_RANDOM = new SecureRandom();
    private final Map<UUID, String> composingRecipients = new HashMap<>();
    private final Map<UUID, String> composingMessages = new HashMap<>();
    private final Map<String, List<UUID>> parcelDisplays = new HashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        mailFile = new File(getDataFolder(), "mail.yml");
        balanceFile = new File(getDataFolder(), "balances.yml");
        mailData = YamlConfiguration.loadConfiguration(mailFile);
        balanceData = YamlConfiguration.loadConfiguration(balanceFile);
        mailIdKey = new NamespacedKey(this, "mail_id");
        parcelEntityKey = new NamespacedKey(this, "parcel_display");
        mailboxOwnerKey = new NamespacedKey(this, "mailbox_owner");
        selectRecipientKey = new NamespacedKey(this, "select_recipient");
        Bukkit.getPluginManager().registerEvents(this, this);
        if (getCommand("em") != null) getCommand("em").setExecutor(this);
        Bukkit.getScheduler().runTaskTimer(this, this::processExpiredParcels, 20L, 20L);
        getLogger().info("EnderMail enabled. Built-in wallet and parcel storage loaded.");
    }

    @Override
    public void onDisable() {
        for (List<UUID> entities : parcelDisplays.values()) {
            for (UUID entityId : entities) {
                for (World world : Bukkit.getWorlds()) {
                    org.bukkit.entity.Entity entity = world.getEntity(entityId);
                    if (entity != null) entity.remove();
                }
            }
        }
        parcelDisplays.clear();
        saveData();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length > 0 && isAdminCommand(args[0])) {
            if (!sender.hasPermission("endermail.admin")) {
                sender.sendMessage(prefix() + ChatColor.RED + "You don't have permission.");
                return true;
            }
            handleAdminCommand(sender, args);
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(prefix() + ChatColor.RED + "Player-only command.");
            return true;
        }
        if (args.length == 0) {
            openMainGui(player);
            return true;
        }
        if (args[0].equalsIgnoreCase("inbox")) {
            openInbox(player);
            return true;
        }
        switch (args[0].toLowerCase()) {
            case "balance" -> player.sendMessage(prefix() + ChatColor.GOLD + money(balance(player.getUniqueId())) + " " + currency());
            case "send" -> sendParcel(player, args);
            case "pay" -> payPlayer(player, args);
            case "help" -> sendHelp(player);
            case "compose" -> openComposeCommand(player, args);
            case "sent" -> openSent(player);
            case "archive" -> openArchive(player);
            case "unread" -> openUnread(player);
            case "block" -> toggleBlock(player, args, true);
            case "unblock" -> toggleBlock(player, args, false);
            case "report" -> reportPlayer(player, args);
            case "mailbox" -> mailboxCommand(player, args);
            default -> sendHelp(player);
        }
        return true;
    }

    private boolean isAdminCommand(String subcommand) {
        return List.of("reload", "give", "set", "check", "clear").contains(subcommand.toLowerCase());
    }

    private void handleAdminCommand(CommandSender sender, String[] args) {
        String sub = args[0].toLowerCase();
        if (sub.equals("reload")) {
            reloadConfig();
            sender.sendMessage(prefix() + ChatColor.GREEN + "Configuration reloaded.");
            return;
        }
        if (args.length < 2) {
            sendAdminHelp(sender);
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            sender.sendMessage(prefix() + ChatColor.RED + "Player must be online.");
            return;
        }
        UUID uuid = target.getUniqueId();
        switch (sub) {
            case "give", "set" -> {
                if (args.length != 3) {
                    sender.sendMessage(prefix() + ChatColor.RED + "Use: /em " + sub + " <player> <amount>");
                    return;
                }
                double amount;
                try {
                    amount = Double.parseDouble(args[2]);
                } catch (NumberFormatException ex) {
                    sender.sendMessage(prefix() + ChatColor.RED + "Enter a valid amount.");
                    return;
                }
                if (!Double.isFinite(amount) || amount < 0) {
                    sender.sendMessage(prefix() + ChatColor.RED + "Amount must be zero or higher.");
                    return;
                }
                double updated = sub.equals("give") ? balance(uuid) + amount : amount;
                if (!Double.isFinite(updated)) {
                    sender.sendMessage(prefix() + ChatColor.RED + "That amount is too large.");
                    return;
                }
                setBalance(uuid, updated);
                sender.sendMessage(prefix() + ChatColor.GREEN + target.getName() + "'s balance is now " + money(updated) + " " + currency() + ".");
                target.sendMessage(prefix() + ChatColor.GOLD + "Your EnderMail balance was updated to " + money(updated) + " " + currency() + ".");
            }
            case "check" -> sender.sendMessage(prefix() + ChatColor.GOLD + target.getName() + "'s balance: " + money(balance(uuid)) + " " + currency());
            case "clear" -> {
                ConfigurationSection section = mailData.getConfigurationSection("parcels." + uuid);
                if (section == null) {
                    sender.sendMessage(prefix() + ChatColor.YELLOW + target.getName() + " has no parcels.");
                    return;
                }
                List<String> ids = new ArrayList<>(section.getKeys(false));
                for (String id : ids) {
                    removeParcelDisplay(id);
                    mailData.set("parcels." + uuid + "." + id, null);
                }
                saveData();
                sender.sendMessage(prefix() + ChatColor.GREEN + "Cleared " + ids.size() + " parcel(s) from " + target.getName() + "'s inbox.");
                target.sendMessage(prefix() + ChatColor.YELLOW + "Your mailbox was cleared by an administrator.");
            }
            default -> sendAdminHelp(sender);
        }
    }

    private void sendAdminHelp(CommandSender sender) {
        sender.sendMessage(ChatColor.DARK_PURPLE + "" + ChatColor.BOLD + "EnderMail Admin Commands");
        sender.sendMessage(ChatColor.LIGHT_PURPLE + "/em reload " + ChatColor.GRAY + "- Reload config");
        sender.sendMessage(ChatColor.LIGHT_PURPLE + "/em give <player> <amount> " + ChatColor.GRAY + "- Add coins");
        sender.sendMessage(ChatColor.LIGHT_PURPLE + "/em set <player> <amount> " + ChatColor.GRAY + "- Set balance");
        sender.sendMessage(ChatColor.LIGHT_PURPLE + "/em check <player> " + ChatColor.GRAY + "- Check balance");
        sender.sendMessage(ChatColor.LIGHT_PURPLE + "/em clear <player> " + ChatColor.GRAY + "- Clear mailbox");
    }

    private void sendParcel(Player sender, String[] args) {
        if (args.length < 3) {
            sender.sendMessage(prefix() + ChatColor.RED + "Use: /mail send <player> <message>");
            return;
        }
        Player recipient = Bukkit.getPlayerExact(args[1]);
        if (recipient == null || !recipient.isOnline()) {
            sender.sendMessage(prefix() + ChatColor.RED + "That player must be online to receive a parcel.");
            return;
        }
        if (recipient.equals(sender)) {
            sender.sendMessage(prefix() + ChatColor.RED + "You cannot send a parcel to yourself.");
            return;
        }
        String message = String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length));
        int maxLength = getConfig().getInt("mail.max-message-length", 180);
        if (message.length() > maxLength) {
            sender.sendMessage(prefix() + ChatColor.RED + "Message too long. Maximum: " + maxLength + " characters.");
            return;
        }
        if (countMail(recipient.getUniqueId()) >= getConfig().getInt("mail.max-inbox-size", 54)) {
            sender.sendMessage(prefix() + ChatColor.RED + "Their mailbox is full.");
            return;
        }
        double postage = getConfig().getDouble("economy.postage-cost", 5.0);
        if (balance(sender.getUniqueId()) < postage) {
            sender.sendMessage(prefix() + ChatColor.RED + getConfig().getString("messages.no-money", "Not enough coins."));
            return;
        }

        setBalance(sender.getUniqueId(), balance(sender.getUniqueId()) - postage);
        String id = UUID.randomUUID().toString();
        String claimPin = generateClaimPin();
        String path = "parcels." + recipient.getUniqueId() + "." + id;
        if (getConfig().getBoolean("mail.pin-protection-enabled", true)) {
            mailData.set(path + ".claim-pin", claimPin);
        }
        mailData.set(path + ".sender", sender.getName());
        mailData.set(path + ".sender-uuid", sender.getUniqueId().toString());
        mailData.set(path + ".message", message);
        long sentAt = System.currentTimeMillis();
        long expiresAt = sentAt + getConfig().getLong("mail.parcel-expiry-hours", 1L) * 3_600_000L;
        mailData.set(path + ".sent-at", sentAt);
        mailData.set(path + ".expires-at", expiresAt);
        mailData.set(path + ".status", "preparing");
        mailData.set("sent." + sender.getUniqueId() + "." + id + ".recipient", recipient.getName());
        mailData.set("sent." + sender.getUniqueId() + "." + id + ".recipient-uuid", recipient.getUniqueId().toString());
        mailData.set("sent." + sender.getUniqueId() + "." + id + ".message", message);
        mailData.set("sent." + sender.getUniqueId() + "." + id + ".sent-at", sentAt);
        mailData.set("sent." + sender.getUniqueId() + "." + id + ".expires-at", expiresAt);
        mailData.set("sent." + sender.getUniqueId() + "." + id + ".status", "preparing");
        saveData();

        sender.sendMessage(prefix() + ChatColor.GREEN + "Your parcel has been dispatched! " + ChatColor.GRAY
                + "(Postage: " + money(postage) + " " + currency() + ")");
        if (getConfig().getBoolean("mail.pin-protection-enabled", true)) {
            sender.sendMessage(prefix() + ChatColor.GOLD + "Parcel claim PIN: " + ChatColor.YELLOW + claimPin
                    + ChatColor.GRAY + " (share this with the recipient)");
        }
        if (getConfig().getBoolean("mail.pin-protection-enabled", true)) {
            recipient.sendMessage(prefix() + ChatColor.GOLD + "Your parcel PIN: " + ChatColor.YELLOW + claimPin
                    + ChatColor.GRAY + " (same PIN as the sender)");
        }
        recipient.sendMessage(prefix() + ChatColor.LIGHT_PURPLE + "New parcel from " + sender.getName()
                + ". A carrier is on its way.");
        recipient.playSound(recipient.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.8f, 1.4f);
        if (getConfig().getBoolean("mail.delivery-carrier-enabled", true)) sendCarrier(recipient, id);
        else spawnParcelDisplay(recipient, id);
    }

    private void payPlayer(Player sender, String[] args) {
        if (args.length != 3) {
            sender.sendMessage(prefix() + ChatColor.RED + "Use: /mail pay <player> <amount>");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        double amount;
        try {
            amount = Double.parseDouble(args[2]);
        } catch (NumberFormatException ex) {
            sender.sendMessage(prefix() + ChatColor.RED + "Enter a valid amount.");
            return;
        }
        if (target == null || target.equals(sender) || !Double.isFinite(amount) || amount <= 0) {
            sender.sendMessage(prefix() + ChatColor.RED + "Invalid player or amount.");
            return;
        }
        if (balance(sender.getUniqueId()) < amount) {
            sender.sendMessage(prefix() + ChatColor.RED + "Not enough coins.");
            return;
        }
        setBalance(sender.getUniqueId(), balance(sender.getUniqueId()) - amount);
        setBalance(target.getUniqueId(), balance(target.getUniqueId()) + amount);
        sender.sendMessage(prefix() + ChatColor.GREEN + "Sent " + money(amount) + " " + currency() + " to " + target.getName() + ".");
        target.sendMessage(prefix() + ChatColor.GREEN + "Received " + money(amount) + " " + currency() + " from " + sender.getName() + ".");
        saveData();
    }

    private void openInbox(Player player) {
        Inventory inventory = Bukkit.createInventory(null, 54, GUI_TITLE);
        ConfigurationSection section = mailData.getConfigurationSection("parcels." + player.getUniqueId());
        List<String> ids = new ArrayList<>();
        if (section != null) ids.addAll(section.getKeys(false));
        ids.sort(Comparator.comparingLong(id -> mailData.getLong("parcels." + player.getUniqueId() + "." + id + ".sent-at")));
        int slot = 10;
        for (String id : ids) {
            if (slot >= 44) break;
            String base = "parcels." + player.getUniqueId() + "." + id;
            String from = mailData.getString(base + ".sender", "Unknown");
            String message = mailData.getString(base + ".message", "");
            ItemStack parcel = new ItemStack(Material.BARREL);
            ItemMeta meta = parcel.getItemMeta();
            meta.setDisplayName(ChatColor.LIGHT_PURPLE + "" + ChatColor.BOLD + "Sealed Parcel");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "From: " + ChatColor.WHITE + from);
            lore.add(ChatColor.YELLOW + "Delivery: " + trackingStatus(mailData.getString(base + ".status", "preparing")));
            lore.add(ChatColor.GOLD + "Expires in: " + remainingTime(mailData.getLong(base + ".expires-at", 0L)));
            lore.add(ChatColor.RED + "Right-click to reject and return");
            lore.add(ChatColor.DARK_GRAY + " ");
            lore.add(ChatColor.YELLOW + "Message preview:");
            lore.add(ChatColor.WHITE + (message.length() > 42 ? message.substring(0, 42) + "..." : message));
            lore.add(ChatColor.GREEN + "Click to accept parcel and enter PIN");
            meta.setLore(lore);
            meta.getPersistentDataContainer().set(mailIdKey, PersistentDataType.STRING, id);
            parcel.setItemMeta(meta);
            inventory.setItem(slot++, parcel);
            if ((slot - 10) % 7 == 0) slot += 2;
        }

        ItemStack wallet = new ItemStack(Material.GOLD_INGOT);
        ItemMeta walletMeta = wallet.getItemMeta();
        walletMeta.setDisplayName(ChatColor.GOLD + "Wallet");
        walletMeta.setLore(List.of(ChatColor.GRAY + "Balance: " + ChatColor.YELLOW
                + money(balance(player.getUniqueId())) + " " + currency()));
        wallet.setItemMeta(walletMeta);
        inventory.setItem(49, wallet);

        ItemStack help = new ItemStack(Material.WRITABLE_BOOK);
        ItemMeta helpMeta = help.getItemMeta();
        helpMeta.setDisplayName(ChatColor.AQUA + "Sending parcels");
        helpMeta.setLore(List.of(ChatColor.GRAY + "/mail send <player> <message>",
                ChatColor.GRAY + "Postage: " + money(getConfig().getDouble("economy.postage-cost", 5.0)) + " " + currency()));
        help.setItemMeta(helpMeta);
        inventory.setItem(45, help);
        player.openInventory(inventory);
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        boolean inboxView = GUI_TITLE.equals(event.getView().getTitle());
        boolean unreadView = (ChatColor.DARK_PURPLE + "EnderMail • Unread").equals(event.getView().getTitle());
        if (!inboxView && !unreadView) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        ItemStack clicked = event.getCurrentItem();
        if (clicked == null || !clicked.hasItemMeta()) return;
        String id = clicked.getItemMeta().getPersistentDataContainer().get(mailIdKey, PersistentDataType.STRING);
        if (id == null) return;
        if (event.isRightClick()) {
            returnParcel(player.getUniqueId(), id, "rejected");
            openInbox(player);
            return;
        }
        collectParcel(player, id);
    }

    @EventHandler
    public void onParcelInteract(PlayerInteractEntityEvent event) {
        if (!(event.getRightClicked() instanceof Interaction interaction)) return;
        String id = interaction.getPersistentDataContainer().get(parcelEntityKey, PersistentDataType.STRING);
        if (id == null) return;
        event.setCancelled(true);
        Player player = event.getPlayer();
        String base = "parcels." + player.getUniqueId() + "." + id;
        if (!mailData.contains(base)) {
            player.sendMessage(prefix() + ChatColor.RED + "This parcel does not belong to you.");
            return;
        }
        collectParcel(player, id);
    }

    @EventHandler
    public void protectParcelEntities(EntityDamageEvent event) {
        if (event.getEntity().getPersistentDataContainer().has(parcelEntityKey, PersistentDataType.STRING)) {
            event.setCancelled(true);
        }
    }

    private void collectParcel(Player player, String id) {
        collectParcel(player, id, false);
    }

    private void collectParcel(Player player, String id, boolean pinVerified) {
        String base = "parcels." + player.getUniqueId() + "." + id;
        if (!mailData.contains(base)) {
            player.sendMessage(prefix() + ChatColor.RED + "This parcel does not belong to you.");
            return;
        }
        long expiresAt = mailData.getLong(base + ".expires-at", 0L);
        if (expiresAt > 0L && expiresAt <= System.currentTimeMillis()) {
            returnParcel(player.getUniqueId(), id, "expired");
            player.sendMessage(prefix() + ChatColor.RED + "This parcel has expired and was returned to its sender.");
            return;
        }
        String requiredPin = mailData.getString(base + ".claim-pin", "");
        if (getConfig().getBoolean("mail.pin-protection-enabled", true)
                && !requiredPin.isBlank() && !pinVerified) {
            pendingParcelPin.put(player.getUniqueId(), id);
            player.closeInventory();
            player.sendMessage(prefix() + ChatColor.GOLD + "This parcel is PIN-protected. Enter its 6-digit PIN in chat, or type cancel.");
            return;
        }
        String from = mailData.getString(base + ".sender", "Unknown");
        String message = mailData.getString(base + ".message", "");
        List<?> storedItems = mailData.getList(base + ".items", List.of());
        List<ItemStack> attachments = new ArrayList<>();
        for (Object value : storedItems) if (value instanceof ItemStack stack && stack.getType() != Material.AIR) attachments.add(stack.clone());
        Inventory capacity = Bukkit.createInventory(null, 36);
        for (int slot = 0; slot < 36; slot++) {
            ItemStack existing = player.getInventory().getItem(slot);
            if (existing != null) capacity.setItem(slot, existing.clone());
        }
        for (ItemStack stack : attachments) {
            if (!capacity.addItem(stack.clone()).isEmpty()) {
                player.sendMessage(prefix() + ChatColor.RED + "Inventory full! Make space before collecting this parcel.");
                return;
            }
        }
        player.closeInventory();
        player.sendMessage(prefix() + ChatColor.LIGHT_PURPLE + "Parcel from " + from + ": " + ChatColor.WHITE + message);
        for (ItemStack stack : attachments) player.getInventory().addItem(stack.clone()).values()
                .forEach(left -> player.getWorld().dropItemNaturally(player.getLocation(), left));
        player.playSound(player.getLocation(), Sound.ITEM_BUNDLE_DROP_CONTENTS, 0.8f, 1.1f);
        ConfigurationSection claimed = mailData.getConfigurationSection(base);
        if (getConfig().getBoolean("mail.archive-claimed-parcels", true) && claimed != null) {
            for (String key : claimed.getKeys(false)) mailData.set("archive." + player.getUniqueId() + "." + id + "." + key, claimed.get(key));
            mailData.set("archive." + player.getUniqueId() + "." + id + ".claimed-at", System.currentTimeMillis());
        }
        mailData.set(base, null);
        removeParcelDisplay(id);
        saveData();
        openInbox(player);
    }

    private void spawnParcelDisplay(Player recipient, String id) {
        updateParcelStatus(recipient.getUniqueId(), id, "delivered");
        Location base = recipient.getLocation().getBlock().getLocation().add(1, 0, 1);
        Block ground = base.clone().subtract(0, 1, 0).getBlock();
        if (!ground.getType().isSolid()) {
            base = recipient.getLocation().getBlock().getLocation();
            ground = base.clone().subtract(0, 1, 0).getBlock();
        }
        if (!ground.getType().isSolid() || !base.getBlock().isPassable()) {
            recipient.sendMessage(prefix() + ChatColor.YELLOW + "Your parcel is ready in /mail (no safe space for the display).");
            return;
        }

        World world = recipient.getWorld();
        BlockDisplay box = world.spawn(base, BlockDisplay.class, display -> {
            display.setBlock(Bukkit.createBlockData(Material.BARREL));
            display.setPersistent(false);
        });
        Interaction hitbox = world.spawn(base.clone().add(0.5, 0.35, 0.5), Interaction.class, interaction -> {
            interaction.setInteractionWidth(1.0f);
            interaction.setInteractionHeight(1.0f);
            interaction.setResponsive(true);
            interaction.setPersistent(false);
            interaction.getPersistentDataContainer().set(parcelEntityKey, PersistentDataType.STRING, id);
        });

        String format = getConfig().getString("mail.hologram-format", "&a&l&n%player_name%");
        String displayName = format.replace("%player_name%", recipient.getName());
        ArmorStand hologram = world.spawn(base.clone().add(0.5, 1.65, 0.5), ArmorStand.class, stand -> {
            stand.setInvisible(true);
            stand.setMarker(true);
            stand.setGravity(false);
            stand.setInvulnerable(true);
            stand.setCustomName(ChatColor.translateAlternateColorCodes('&', displayName));
            stand.setCustomNameVisible(true);
            stand.setPersistent(false);
        });

        parcelDisplays.put(id, List.of(box.getUniqueId(), hitbox.getUniqueId(), hologram.getUniqueId()));
        recipient.sendMessage(prefix() + ChatColor.GREEN + "Your parcel has arrived! Right-click the parcel box to collect it.");
        recipient.playSound(recipient.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 0.7f, 1.6f);
        world.spawnParticle(Particle.PORTAL, base.clone().add(0.5, 0.8, 0.5), 20, 0.35, 0.5, 0.35, 0.05);
    }

    private void removeParcelDisplay(String id) {
        List<UUID> entities = parcelDisplays.remove(id);
        if (entities == null) return;
        for (UUID entityId : entities) {
            for (World world : Bukkit.getWorlds()) {
                org.bukkit.entity.Entity entity = world.getEntity(entityId);
                if (entity != null) entity.remove();
            }
        }
    }

    private void sendCarrier(Player recipient, String parcelId) {
        updateParcelStatus(recipient.getUniqueId(), parcelId, "in_transit");
        World world = recipient.getWorld();
        Location origin = recipient.getLocation().clone();
        double distance = getConfig().getDouble("mail.delivery-carrier-spawn-distance", 9.0);
        Location spawn = origin.clone().add(-distance, 0, -distance);
        spawn.setY(world.getHighestBlockYAt(spawn) + 1.0);
        if (!spawn.getBlock().isPassable() || !spawn.clone().add(0, 1, 0).getBlock().isPassable()) {
            spawn = origin.clone().add(distance, 0, distance);
            spawn.setY(world.getHighestBlockYAt(spawn) + 1.0);
        }
        Enderman carrier = world.spawn(spawn, Enderman.class, mob -> {
            mob.setCustomName(ChatColor.LIGHT_PURPLE + "EnderMail Carrier");
            mob.setCustomNameVisible(true);
            mob.setCanPickupItems(false);
            mob.setPersistent(false);
            mob.setTarget(null);
            ItemStack cap = new ItemStack(Material.LEATHER_HELMET);
            LeatherArmorMeta capMeta = (LeatherArmorMeta) cap.getItemMeta();
            capMeta.setColor(Color.RED);
            cap.setItemMeta(capMeta);
            mob.getEquipment().setHelmet(cap);
            mob.getEquipment().setHelmetDropChance(0.0f);
        });

        new BukkitRunnable() {
            private int ticks = 0;
            @Override
            public void run() {
                if (!carrier.isValid() || !recipient.isOnline() || !recipient.getWorld().equals(world)) {
                    carrier.remove();
                    cancel();
                    return;
                }
                if (ticks++ > 240) {
                    carrier.remove();
                    spawnParcelDisplay(recipient, parcelId);
                    cancel();
                    return;
                }
                double arrive = getConfig().getDouble("mail.delivery-carrier-arrival-distance", 2.8);
                if (carrier.getLocation().distanceSquared(recipient.getLocation()) <= arrive * arrive) {
                    carrier.getPathfinder().stopPathfinding();
                    Location effect = recipient.getLocation().clone().add(0, 1, 0);
                    world.spawnParticle(Particle.PORTAL, effect, 24, 0.45, 0.7, 0.45, 0.08);
                    spawnParcelDisplay(recipient, parcelId);
                    carrier.remove();
                    cancel();
                    return;
                }
                carrier.getPathfinder().moveTo(recipient.getLocation(),
                        getConfig().getDouble("mail.delivery-carrier-speed", 1.15));
            }
        }.runTaskTimer(this, 1L, 10L);
    }


    private String mainTitle() {
        return ChatColor.DARK_PURPLE + "EnderMail";
    }

    private String playerSelectTitle() {
        return ChatColor.DARK_PURPLE + "EnderMail • Choose Player";
    }

    private String composeTitle() {
        return ChatColor.DARK_PURPLE + "EnderMail • Add Items";
    }

    private void openMainGui(Player player) {
        Inventory inv = Bukkit.createInventory(null, 27, mainTitle());
        ItemStack choose = new ItemStack(Material.PLAYER_HEAD);
        ItemMeta chooseMeta = choose.getItemMeta();
        chooseMeta.setDisplayName(ChatColor.GREEN + "" + ChatColor.BOLD + "Choose Player");
        String selected = selectedRecipients.get(player.getUniqueId());
        String selectedName = selected == null ? "None selected" : Bukkit.getOfflinePlayer(UUID.fromString(selected)).getName();
        chooseMeta.setLore(List.of(ChatColor.GRAY + "Recipient: " + (selectedName == null ? "None selected" : selectedName),
                ChatColor.YELLOW + "Click to choose a player"));
        choose.setItemMeta(chooseMeta);
        inv.setItem(11, choose);

        ItemStack add = new ItemStack(Material.CHEST);
        ItemMeta addMeta = add.getItemMeta();
        addMeta.setDisplayName(ChatColor.LIGHT_PURPLE + "" + ChatColor.BOLD + "Add Items");
        addMeta.setLore(List.of(ChatColor.GRAY + "Open the parcel inventory",
                ChatColor.YELLOW + "Save button is inside"));
        add.setItemMeta(addMeta);
        inv.setItem(13, add);

        ItemStack sent = new ItemStack(Material.WRITABLE_BOOK);
        ItemMeta sentMeta = sent.getItemMeta();
        sentMeta.setDisplayName(ChatColor.AQUA + "" + ChatColor.BOLD + "Sent");
        sentMeta.setLore(List.of(ChatColor.GRAY + "View your sent parcels"));
        sent.setItemMeta(sentMeta);
        inv.setItem(15, sent);

        ItemStack blocked = new ItemStack(Material.BARRIER);
        ItemMeta blockedMeta = blocked.getItemMeta();
        blockedMeta.setDisplayName(ChatColor.RED + "" + ChatColor.BOLD + "Block List");
        blockedMeta.setLore(List.of(ChatColor.GRAY + "Manage blocked players"));
        blocked.setItemMeta(blockedMeta);
        inv.setItem(17, blocked);

        ItemStack history = new ItemStack(Material.CHEST_MINECART);
        ItemMeta historyMeta = history.getItemMeta();
        historyMeta.setDisplayName(ChatColor.LIGHT_PURPLE + "" + ChatColor.BOLD + "Parcel History");
        historyMeta.setLore(List.of(ChatColor.GRAY + "View claimed parcel history"));
        history.setItemMeta(historyMeta);
        inv.setItem(22, history);
        player.openInventory(inv);
    }

    private String blockedTitle() {
        return ChatColor.DARK_PURPLE + "EnderMail • Block List";
    }

    private void openPlayerSelect(Player player) {
        int page = Math.max(0, playerSelectPages.getOrDefault(player.getUniqueId(), 0));
        Inventory inv = Bukkit.createInventory(null, 54, playerSelectTitle());
        List<UUID> ordered = new ArrayList<>();
        for (String id : mailData.getStringList("recent." + player.getUniqueId())) {
            try {
                UUID uuid = UUID.fromString(id);
                if (!uuid.equals(player.getUniqueId()) && !ordered.contains(uuid)) ordered.add(uuid);
            } catch (IllegalArgumentException ignored) { }
        }
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (!online.equals(player) && !ordered.contains(online.getUniqueId())) ordered.add(online.getUniqueId());
        }
        int pages = Math.max(1, (int) Math.ceil(ordered.size() / 45.0));
        page = Math.min(page, pages - 1);
        playerSelectPages.put(player.getUniqueId(), page);
        int start = page * 45;
        int end = Math.min(start + 45, ordered.size());
        int slot = 0;
        for (int i = start; i < end; i++) {
            UUID uuid = ordered.get(i);
            OfflinePlayer target = Bukkit.getOfflinePlayer(uuid);
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta meta = (SkullMeta) head.getItemMeta();
            if (target.getName() != null) meta.setOwningPlayer(target);
            boolean online = target.isOnline();
            meta.setDisplayName((online ? ChatColor.GREEN : ChatColor.GRAY) + (target.getName() == null ? "Unknown Player" : target.getName()));
            meta.setLore(List.of(ChatColor.GRAY + (online ? "Online" : "Offline"),
                    ChatColor.YELLOW + "Click to select this player"));
            meta.getPersistentDataContainer().set(selectRecipientKey, PersistentDataType.STRING, uuid.toString());
            head.setItemMeta(meta);
            inv.setItem(slot++, head);
        }
        if (ordered.isEmpty()) {
            ItemStack empty = new ItemStack(Material.BARRIER);
            ItemMeta meta = empty.getItemMeta();
            meta.setDisplayName(ChatColor.RED + "No players found");
            empty.setItemMeta(meta);
            inv.setItem(22, empty);
        }
        ItemStack previous = new ItemStack(Material.ARROW);
        ItemMeta prevMeta = previous.getItemMeta();
        prevMeta.setDisplayName(ChatColor.YELLOW + "Previous Page");
        previous.setItemMeta(prevMeta);
        inv.setItem(48, previous);
        ItemStack pageItem = new ItemStack(Material.PAPER);
        ItemMeta pageMeta = pageItem.getItemMeta();
        pageMeta.setDisplayName(ChatColor.GOLD + "Page " + (page + 1) + " / " + pages);
        pageItem.setItemMeta(pageMeta);
        inv.setItem(49, pageItem);
        ItemStack next = new ItemStack(Material.ARROW);
        ItemMeta nextMeta = next.getItemMeta();
        nextMeta.setDisplayName(ChatColor.YELLOW + "Next Page");
        next.setItemMeta(nextMeta);
        inv.setItem(50, next);
        player.openInventory(inv);
    }

    private void openBlockList(Player player) {
        Inventory inv = Bukkit.createInventory(null, 54, blockedTitle());
        List<String> blocked = mailData.getStringList("blocked." + player.getUniqueId());
        int slot = 0;
        for (String id : blocked) {
            if (slot >= 45) break;
            try {
                OfflinePlayer target = Bukkit.getOfflinePlayer(UUID.fromString(id));
                ItemStack head = new ItemStack(Material.PLAYER_HEAD);
                SkullMeta meta = (SkullMeta) head.getItemMeta();
                if (target.getName() != null) meta.setOwningPlayer(target);
                meta.setDisplayName(ChatColor.RED + (target.getName() == null ? "Unknown Player" : target.getName()));
                meta.setLore(List.of(ChatColor.YELLOW + "Click to unblock"));
                meta.getPersistentDataContainer().set(selectRecipientKey, PersistentDataType.STRING, id);
                head.setItemMeta(meta);
                inv.setItem(slot++, head);
            } catch (IllegalArgumentException ignored) { }
        }
        if (slot == 0) {
            ItemStack empty = new ItemStack(Material.LIME_DYE);
            ItemMeta meta = empty.getItemMeta();
            meta.setDisplayName(ChatColor.GREEN + "Your block list is empty");
            empty.setItemMeta(meta);
            inv.setItem(22, empty);
        }
        ItemStack back = new ItemStack(Material.ARROW);
        ItemMeta backMeta = back.getItemMeta();
        backMeta.setDisplayName(ChatColor.YELLOW + "Back to EnderMail");
        back.setItemMeta(backMeta);
        inv.setItem(49, back);
        player.openInventory(inv);
    }

    private void openComposeCommand(Player player, String[] args) {
        if (args.length < 2) {
            player.sendMessage(prefix() + ChatColor.RED + "Use: /em compose <player> [message]");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null || target.equals(player)) {
            player.sendMessage(prefix() + ChatColor.RED + "Choose another online player.");
            return;
        }
        if (mailData.getStringList("blocked." + target.getUniqueId()).contains(player.getUniqueId().toString())) {
            player.sendMessage(prefix() + ChatColor.RED + "That player has blocked your mail.");
            return;
        }
        selectedRecipients.put(player.getUniqueId(), target.getUniqueId().toString());
        composingRecipients.put(player.getUniqueId(), target.getUniqueId().toString());
        composingMessages.put(player.getUniqueId(), args.length > 2 ? String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)) : "");
        openComposeInventory(player);
    }

    private void openComposeInventory(Player player) {
        String recipientText = selectedRecipients.get(player.getUniqueId());
        if (recipientText == null) {
            player.sendMessage(prefix() + ChatColor.RED + "Choose a player first.");
            openMainGui(player);
            return;
        }
        Player target = Bukkit.getPlayer(UUID.fromString(recipientText));
        if (target == null || !target.isOnline() || target.equals(player)) {
            player.sendMessage(prefix() + ChatColor.RED + "Selected player must be online.");
            selectedRecipients.remove(player.getUniqueId());
            openMainGui(player);
            return;
        }
        if (mailData.getStringList("blocked." + target.getUniqueId()).contains(player.getUniqueId().toString())) {
            player.sendMessage(prefix() + ChatColor.RED + "That player has blocked your mail.");
            return;
        }
        composingRecipients.put(player.getUniqueId(), recipientText);
        composingMessages.putIfAbsent(player.getUniqueId(), "");
        Inventory inv = Bukkit.createInventory(null, 54, composeTitle());
        ItemStack save = new ItemStack(Material.LIME_CONCRETE);
        ItemMeta meta = save.getItemMeta();
        meta.setDisplayName(ChatColor.GREEN + "" + ChatColor.BOLD + "SAVE & SEND");
        meta.setLore(List.of(ChatColor.GRAY + "To: " + target.getName(),
                ChatColor.GRAY + "Put item stacks in slots 0-44.",
                ChatColor.YELLOW + "Click to save and send this parcel."));
        save.setItemMeta(meta);
        inv.setItem(49, save);
        ItemStack note = new ItemStack(Material.WRITABLE_BOOK);
        ItemMeta noteMeta = note.getItemMeta();
        noteMeta.setDisplayName(ChatColor.AQUA + "Parcel recipient");
        noteMeta.setLore(List.of(ChatColor.GRAY + "Sending to: " + target.getName()));
        note.setItemMeta(noteMeta);
        inv.setItem(45, note);
        ItemStack messageButton = new ItemStack(Material.NAME_TAG);
        ItemMeta messageMeta = messageButton.getItemMeta();
        messageMeta.setDisplayName(ChatColor.YELLOW + "Set Custom Message");
        String currentMessage = composingMessages.getOrDefault(player.getUniqueId(), "");
        messageMeta.setLore(List.of(ChatColor.GRAY + (currentMessage.isBlank() ? "No message set" : currentMessage),
                ChatColor.YELLOW + "Click, then type your message in chat"));
        messageButton.setItemMeta(messageMeta);
        inv.setItem(47, messageButton);
        player.openInventory(inv);
    }

    private void finishCompose(Player player) {
        UUID senderId = player.getUniqueId();
        String recipientText = composingRecipients.get(senderId);
        if (recipientText == null) return;
        Player recipient = Bukkit.getPlayer(UUID.fromString(recipientText));
        if (recipient == null) {
            player.sendMessage(prefix() + ChatColor.RED + "Recipient must stay online while sending.");
            player.closeInventory();
            return;
        }
        String message = composingMessages.getOrDefault(senderId, "");
        if (message.length() > getConfig().getInt("mail.max-message-length", 180)) {
            player.sendMessage(prefix() + ChatColor.RED + "Message is too long.");
            return;
        }
        if (countMail(recipient.getUniqueId()) >= getConfig().getInt("mail.max-inbox-size", 54)) {
            player.sendMessage(prefix() + ChatColor.RED + "Their mailbox is full.");
            return;
        }
        if (mailData.getStringList("blocked." + recipient.getUniqueId()).contains(senderId.toString())) {
            player.sendMessage(prefix() + ChatColor.RED + "That player has blocked your mail.");
            player.closeInventory();
            return;
        }
        List<ItemStack> attachments = new ArrayList<>();
        for (int slot = 0; slot < 45; slot++) {
            ItemStack item = player.getOpenInventory().getTopInventory().getItem(slot);
            if (item != null && item.getType() != Material.AIR) attachments.add(item.clone());
        }
        if (attachments.isEmpty() && message.isBlank()) {
            player.sendMessage(prefix() + ChatColor.RED + "Add items or a message first.");
            return;
        }
        double postage = getConfig().getDouble("economy.postage-cost", 5.0)
                + getConfig().getDouble("economy.item-parcel-cost", 2.0) * attachments.size();
        if (balance(senderId) < postage) {
            player.sendMessage(prefix() + ChatColor.RED + "Not enough coins. Required: " + money(postage));
            return;
        }
        String id = UUID.randomUUID().toString();
        String claimPin = generateClaimPin();
        String base = "parcels." + recipient.getUniqueId() + "." + id;
        if (getConfig().getBoolean("mail.pin-protection-enabled", true)) {
            mailData.set(base + ".claim-pin", claimPin);
        }
        mailData.set(base + ".sender", player.getName());
        mailData.set(base + ".sender-uuid", senderId.toString());
        mailData.set(base + ".message", message);
        long sentAt = System.currentTimeMillis();
        long expiresAt = sentAt + getConfig().getLong("mail.parcel-expiry-hours", 1L) * 3_600_000L;
        mailData.set(base + ".sent-at", sentAt);
        mailData.set(base + ".expires-at", expiresAt);
        mailData.set(base + ".status", "preparing");
        mailData.set(base + ".items", attachments);
        mailData.set("sent." + senderId + "." + id + ".recipient", recipient.getName());
        mailData.set("sent." + senderId + "." + id + ".recipient-uuid", recipient.getUniqueId().toString());
        mailData.set("sent." + senderId + "." + id + ".message", message);
        mailData.set("sent." + senderId + "." + id + ".sent-at", sentAt);
        mailData.set("sent." + senderId + "." + id + ".expires-at", expiresAt);
        mailData.set("sent." + senderId + "." + id + ".status", "preparing");
        List<String> recentPlayers = new ArrayList<>(mailData.getStringList("recent." + senderId));
        recentPlayers.remove(recipient.getUniqueId().toString());
        recentPlayers.add(0, recipient.getUniqueId().toString());
        if (recentPlayers.size() > 20) recentPlayers = new ArrayList<>(recentPlayers.subList(0, 20));
        mailData.set("recent." + senderId, recentPlayers);
        setBalance(senderId, balance(senderId) - postage);
        for (int slot = 0; slot < 45; slot++) player.getOpenInventory().getTopInventory().setItem(slot, null);
        composingRecipients.remove(senderId);
        composingMessages.remove(senderId);
        player.closeInventory();
        saveData();
        player.sendMessage(prefix() + ChatColor.GREEN + "Parcel sent to " + recipient.getName() + ".");
        if (getConfig().getBoolean("mail.pin-protection-enabled", true)) {
            player.sendMessage(prefix() + ChatColor.GOLD + "Parcel claim PIN: " + ChatColor.YELLOW + claimPin
                    + ChatColor.GRAY + " (share this with the recipient)");
        }
        if (getConfig().getBoolean("mail.pin-protection-enabled", true)) {
            recipient.sendMessage(prefix() + ChatColor.GOLD + "Your parcel PIN: " + ChatColor.YELLOW + claimPin
                    + ChatColor.GRAY + " (same PIN as the sender)");
        }
        recipient.sendMessage(prefix() + ChatColor.LIGHT_PURPLE + "A parcel from " + player.getName() + " is on its way.");
        if (getConfig().getBoolean("mail.delivery-carrier-enabled", true)) sendCarrier(recipient, id);
        else spawnParcelDisplay(recipient, id);
    }

    @EventHandler
    public void onMainGuiClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        String title = event.getView().getTitle();
        if (mainTitle().equals(title)) {
            event.setCancelled(true);
            if (event.getRawSlot() >= 0 && event.getRawSlot() < 27) player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.65f, 1.25f);
            switch (event.getRawSlot()) {
                case 11 -> openPlayerSelect(player);
                case 13 -> openComposeInventory(player);
                case 15 -> openSent(player);
                case 17 -> openBlockList(player);
                case 22 -> openArchive(player);
                default -> { }
            }
            return;
        }
        if ((ChatColor.DARK_PURPLE + "EnderMail • Sent").equals(title)) {
            event.setCancelled(true);
            if (event.getRawSlot() < 0 || event.getRawSlot() >= 45) return;
            ItemStack clicked = event.getCurrentItem();
            if (clicked == null || !clicked.hasItemMeta()) return;
            String id = clicked.getItemMeta().getPersistentDataContainer().get(mailIdKey, PersistentDataType.STRING);
            if (id != null) openTracking(player, id);
            return;
        }
        if ((ChatColor.DARK_PURPLE + "EnderMail • Tracking").equals(title)) {
            event.setCancelled(true);
            if (event.getRawSlot() == 22) openSent(player);
            return;
        }
        if (blockedTitle().equals(title)) {
            event.setCancelled(true);
            if (event.getRawSlot() == 49) {
                openMainGui(player);
                return;
            }
            if (event.getRawSlot() < 0 || event.getRawSlot() >= 45) return;
            ItemStack clicked = event.getCurrentItem();
            if (clicked == null || !clicked.hasItemMeta()) return;
            String id = clicked.getItemMeta().getPersistentDataContainer().get(selectRecipientKey, PersistentDataType.STRING);
            if (id == null) return;
            List<String> blocked = new ArrayList<>(mailData.getStringList("blocked." + player.getUniqueId()));
            blocked.remove(id);
            mailData.set("blocked." + player.getUniqueId(), blocked);
            saveData();
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.7f, 1.5f);
            player.sendMessage(prefix() + ChatColor.GREEN + "Player unblocked.");
            openBlockList(player);
            return;
        }
        if (playerSelectTitle().equals(title)) {
            event.setCancelled(true);
            if (event.getRawSlot() == 48) {
                playerSelectPages.put(player.getUniqueId(), Math.max(0, playerSelectPages.getOrDefault(player.getUniqueId(), 0) - 1));
                player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.7f, 1.0f);
                openPlayerSelect(player);
                return;
            }
            if (event.getRawSlot() == 50) {
                playerSelectPages.put(player.getUniqueId(), playerSelectPages.getOrDefault(player.getUniqueId(), 0) + 1);
                player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.7f, 1.3f);
                openPlayerSelect(player);
                return;
            }
            if (event.getRawSlot() < 0 || event.getRawSlot() >= 45) return;
            ItemStack item = event.getCurrentItem();
            if (item == null || !item.hasItemMeta()) return;
            String targetId = item.getItemMeta().getPersistentDataContainer().get(selectRecipientKey, PersistentDataType.STRING);
            if (targetId == null) return;
            Player target = Bukkit.getPlayer(UUID.fromString(targetId));
            if (target == null || target.equals(player)) {
                player.sendMessage(prefix() + ChatColor.RED + "That player is no longer online.");
                openPlayerSelect(player);
                return;
            }
            if (mailData.getStringList("blocked." + target.getUniqueId()).contains(player.getUniqueId().toString())) {
                player.sendMessage(prefix() + ChatColor.RED + "That player has blocked your mail.");
                return;
            }
            selectedRecipients.put(player.getUniqueId(), targetId);
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 1.3f);
            player.sendMessage(prefix() + ChatColor.GREEN + "Selected " + target.getName() + ".");
            openMainGui(player);
        }
    }

    @EventHandler
    public void onComposeClick(InventoryClickEvent event) {
        if (!composeTitle().equals(event.getView().getTitle())) return;
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (event.getRawSlot() == 49) {
            event.setCancelled(true);
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.8f, 1.5f);
            finishCompose(player);
        } else if (event.getRawSlot() == 47) {
            event.setCancelled(true);
            pendingMessageInput.put(player.getUniqueId(), true);
            player.closeInventory();
            player.sendMessage(prefix() + ChatColor.YELLOW + "Type your parcel message in chat. Type 'cancel' to cancel.");
        } else if (event.getRawSlot() >= 45 && event.getRawSlot() < 54) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onParcelMessageChat(AsyncPlayerChatEvent event) {
        Player player = event.getPlayer();
        UUID playerId = player.getUniqueId();
        boolean waitingForPin = pendingParcelPin.containsKey(playerId);
        boolean waitingForMessage = pendingMessageInput.containsKey(playerId);
        if (!waitingForPin && !waitingForMessage) return;
        event.setCancelled(true);
        String message = event.getMessage().trim();
        Bukkit.getScheduler().runTask(this, () -> {
            if (waitingForPin) {
                String parcelId = pendingParcelPin.remove(playerId);
                if (parcelId == null) return;
                if (message.equalsIgnoreCase("cancel")) {
                    player.sendMessage(prefix() + ChatColor.YELLOW + "Parcel verification cancelled.");
                    return;
                }
                String pinPath = "parcels." + playerId + "." + parcelId + ".claim-pin";
                String expectedPin = mailData.getString(pinPath, "");
                if (!expectedPin.isBlank() && expectedPin.equals(message)) {
                    player.sendMessage(prefix() + ChatColor.GREEN + "PIN verified. Parcel unlocked.");
                    collectParcel(player, parcelId, true);
                } else {
                    pendingParcelPin.put(playerId, parcelId);
                    player.sendMessage(prefix() + ChatColor.RED + "Incorrect PIN. Try again, or type cancel.");
                }
                return;
            }
            pendingMessageInput.remove(playerId);
            if (message.equalsIgnoreCase("cancel")) {
                player.sendMessage(prefix() + ChatColor.YELLOW + "Message input cancelled.");
            } else if (message.length() > getConfig().getInt("mail.max-message-length", 180)) {
                player.sendMessage(prefix() + ChatColor.RED + "Message too long. Maximum: " + getConfig().getInt("mail.max-message-length", 180));
            } else {
                composingMessages.put(playerId, message);
                player.sendMessage(prefix() + ChatColor.GREEN + "Parcel message saved.");
            }
            if (selectedRecipients.containsKey(playerId)) openComposeInventory(player);
            else openMainGui(player);
        });
    }

    @EventHandler
    public void onComposeClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        if (pendingMessageInput.containsKey(player.getUniqueId())) return;
        if (!composingRecipients.containsKey(player.getUniqueId())) return;
        composingRecipients.remove(player.getUniqueId());
        composingMessages.remove(player.getUniqueId());
        Inventory inv = event.getInventory();
        for (int slot = 0; slot < 45; slot++) {
            ItemStack item = inv.getItem(slot);
            if (item != null && item.getType() != Material.AIR) {
                Map<Integer, ItemStack> leftovers = player.getInventory().addItem(item);
                leftovers.values().forEach(left -> player.getWorld().dropItemNaturally(player.getLocation(), left));
            }
        }
    }

    private void openSent(Player player) {
        Inventory inv = Bukkit.createInventory(null, 54, ChatColor.DARK_PURPLE + "EnderMail • Sent");
        ConfigurationSection section = mailData.getConfigurationSection("sent." + player.getUniqueId());
        int slot = 0;
        if (section != null) for (String id : section.getKeys(false)) {
            if (slot >= 45) break;
            String base = "sent." + player.getUniqueId() + "." + id;
            ItemStack icon = new ItemStack(Material.PAPER);
            ItemMeta meta = icon.getItemMeta();
            meta.setDisplayName(ChatColor.LIGHT_PURPLE + "Sent parcel");
            long expiresAt = mailData.getLong(base + ".expires-at", 0L);
            boolean returned = mailData.getBoolean(base + ".return-parcel", false);
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "To: " + mailData.getString(base + ".recipient", "Unknown"));
            lore.add(ChatColor.YELLOW + "Status: " + trackingStatus(mailData.getString(base + ".status", "preparing")));
            lore.add(ChatColor.GOLD + (returned ? "Returned parcel" : "Expires in: " + remainingTime(expiresAt)));
            lore.add(ChatColor.GREEN + "Click to view delivery tracking");
            meta.setLore(lore);
            meta.getPersistentDataContainer().set(mailIdKey, PersistentDataType.STRING, id);
            icon.setItemMeta(meta);
            inv.setItem(slot++, icon);
        }
        player.openInventory(inv);
    }

    private void openTracking(Player player, String id) {
        String base = "sent." + player.getUniqueId() + "." + id;
        if (!mailData.contains(base)) return;
        String recipient = mailData.getString(base + ".recipient", "Unknown");
        String message = mailData.getString(base + ".message", "");
        String status = mailData.getString(base + ".status", "preparing");
        long expiresAt = mailData.getLong(base + ".expires-at", 0L);
        boolean returned = mailData.getBoolean(base + ".return-parcel", false);
        Inventory inv = Bukkit.createInventory(null, 27, ChatColor.DARK_PURPLE + "EnderMail • Tracking");
        Material iconType = status.equalsIgnoreCase("delivered") ? Material.LIME_DYE
                : status.equalsIgnoreCase("in_transit") ? Material.ENDER_PEARL : Material.CLOCK;
        ItemStack tracker = new ItemStack(iconType);
        ItemMeta meta = tracker.getItemMeta();
        meta.setDisplayName(ChatColor.LIGHT_PURPLE + "" + ChatColor.BOLD + "Parcel Tracking");
        meta.setLore(List.of(ChatColor.GRAY + "Recipient: " + ChatColor.WHITE + recipient,
                ChatColor.GRAY + "Status: " + trackingStatus(status),
                ChatColor.GOLD + (returned ? "Returned parcel" : "Expires in: " + remainingTime(expiresAt)),
                ChatColor.GRAY + "Message: " + (message.isBlank() ? "None" : message)));
        tracker.setItemMeta(meta);
        inv.setItem(13, tracker);
        ItemStack back = new ItemStack(Material.ARROW);
        ItemMeta backMeta = back.getItemMeta();
        backMeta.setDisplayName(ChatColor.YELLOW + "Back to Sent");
        back.setItemMeta(backMeta);
        inv.setItem(22, back);
        player.openInventory(inv);
    }

    private String remainingTime(long expiresAt) {
        if (expiresAt <= 0L) return "No expiry";
        long seconds = Math.max(0L, expiresAt - System.currentTimeMillis()) / 1000L;
        long hours = seconds / 3600L;
        long minutes = (seconds % 3600L) / 60L;
        long secs = seconds % 60L;
        return hours > 0 ? String.format(java.util.Locale.ROOT, "%dh %02dm", hours, minutes)
                : String.format(java.util.Locale.ROOT, "%dm %02ds", minutes, secs);
    }

    private void processExpiredParcels() {
        ConfigurationSection all = mailData.getConfigurationSection("parcels");
        if (all == null) return;
        long now = System.currentTimeMillis();
        for (String recipientText : new ArrayList<>(all.getKeys(false))) {
            UUID recipientId;
            try { recipientId = UUID.fromString(recipientText); }
            catch (IllegalArgumentException ex) { continue; }
            ConfigurationSection section = mailData.getConfigurationSection("parcels." + recipientText);
            if (section == null) continue;
            for (String id : new ArrayList<>(section.getKeys(false))) {
                String base = "parcels." + recipientText + "." + id;
                long expiry = mailData.getLong(base + ".expires-at", 0L);
                if (!mailData.getBoolean(base + ".return-parcel", false) && expiry > 0L && expiry <= now) {
                    returnParcel(recipientId, id, "expired");
                }
            }
        }
    }

    private void returnParcel(UUID recipientId, String id, String reason) {
        String base = "parcels." + recipientId + "." + id;
        if (!mailData.contains(base)) return;
        UUID senderId;
        try { senderId = UUID.fromString(mailData.getString(base + ".sender-uuid", "")); }
        catch (IllegalArgumentException ex) {
            mailData.set(base, null);
            removeParcelDisplay(id);
            saveData();
            return;
        }
        String originalSent = "sent." + senderId + "." + id;
        mailData.set(originalSent + ".status", reason);
        mailData.set(originalSent + ".returned-at", System.currentTimeMillis());
        String returnedId = UUID.randomUUID().toString();
        String returnedBase = "parcels." + senderId + "." + returnedId;
        Player recipient = Bukkit.getPlayer(recipientId);
        String returnSenderName = recipient != null ? recipient.getName() : "Player";
        mailData.set(returnedBase + ".sender", returnSenderName);
        mailData.set(returnedBase + ".sender-uuid", recipientId.toString());
        mailData.set(returnedBase + ".message", reason.equals("expired")
                ? "Returned: parcel expired after 1 hour." : "Returned: recipient rejected the parcel.");
        mailData.set(returnedBase + ".sent-at", System.currentTimeMillis());
        mailData.set(returnedBase + ".status", "delivered");
        mailData.set(returnedBase + ".return-parcel", true);
        mailData.set(returnedBase + ".items", mailData.getList(base + ".items", List.of()));
        mailData.set(returnedBase + ".claim-pin", generateClaimPin());
        mailData.set(base, null);
        removeParcelDisplay(id);
        saveData();
        Player sender = Bukkit.getPlayer(senderId);
        if (sender != null) {
            sender.sendMessage(prefix() + ChatColor.YELLOW + "Your parcel was " + reason + " and returned to your inbox.");
            sender.sendMessage(prefix() + ChatColor.GOLD + "Return parcel PIN: " + ChatColor.YELLOW
                    + mailData.getString(returnedBase + ".claim-pin"));
            openInbox(sender);
        }
        if (recipient != null) recipient.sendMessage(prefix() + ChatColor.YELLOW
                + (reason.equals("expired") ? "Parcel expired and was returned to its sender."
                : "Parcel rejected and returned to its sender."));
    }

    private String generateClaimPin() {
        return String.format(java.util.Locale.ROOT, "%06d", PIN_RANDOM.nextInt(1_000_000));
    }

    private String trackingStatus(String status) {
        return switch (status.toLowerCase()) {
            case "in_transit" -> ChatColor.AQUA + "In Transit";
            case "delivered" -> ChatColor.GREEN + "Delivered";
            case "rejected" -> ChatColor.RED + "Rejected • Returned";
            case "expired" -> ChatColor.RED + "Expired • Returned";
            default -> ChatColor.YELLOW + "Preparing";
        };
    }

    private void updateParcelStatus(UUID recipientId, String id, String status) {
        String parcelBase = "parcels." + recipientId + "." + id;
        if (!mailData.contains(parcelBase)) return;
        mailData.set(parcelBase + ".status", status);
        String senderId = mailData.getString(parcelBase + ".sender-uuid", "");
        if (!senderId.isBlank()) mailData.set("sent." + senderId + "." + id + ".status", status);
        saveData();
    }


    private void openArchive(Player player) {
        Inventory inv = Bukkit.createInventory(null, 54, ChatColor.DARK_PURPLE + "EnderMail • Archive");
        ConfigurationSection section = mailData.getConfigurationSection("archive." + player.getUniqueId());
        int slot = 0;
        if (section != null) for (String id : section.getKeys(false)) {
            if (slot >= 45) break;
            String base = "archive." + player.getUniqueId() + "." + id;
            ItemStack icon = new ItemStack(Material.BARREL);
            ItemMeta meta = icon.getItemMeta();
            meta.setDisplayName(ChatColor.GRAY + "Claimed parcel");
            meta.setLore(List.of(ChatColor.GRAY + "From: " + mailData.getString(base + ".sender", "Unknown"),
                    ChatColor.DARK_GRAY + mailData.getString(base + ".message", "No message")));
            icon.setItemMeta(meta);
            inv.setItem(slot++, icon);
        }
        player.openInventory(inv);
    }

    private void openUnread(Player player) {
        Inventory inv = Bukkit.createInventory(null, 54, ChatColor.DARK_PURPLE + "EnderMail • Unread");
        ConfigurationSection section = mailData.getConfigurationSection("parcels." + player.getUniqueId());
        int slot = 0;
        if (section != null) for (String id : section.getKeys(false)) {
            if (slot >= 45) break;
            String base = "parcels." + player.getUniqueId() + "." + id;
            if (mailData.getBoolean(base + ".read", false)) continue;
            ItemStack icon = new ItemStack(Material.BARREL);
            ItemMeta meta = icon.getItemMeta();
            meta.setDisplayName(ChatColor.GREEN + "NEW • Parcel");
            meta.setLore(List.of(ChatColor.GRAY + "From: " + mailData.getString(base + ".sender", "Unknown"),
                    ChatColor.YELLOW + "Delivery: " + trackingStatus(mailData.getString(base + ".status", "preparing")),
                    ChatColor.GOLD + "Expires in: " + remainingTime(mailData.getLong(base + ".expires-at", 0L)),
                    ChatColor.RED + "Right-click to reject and return",
                    ChatColor.YELLOW + "Open /em to collect"));
            meta.getPersistentDataContainer().set(mailIdKey, PersistentDataType.STRING, id);
            icon.setItemMeta(meta);
            inv.setItem(slot++, icon);
        }
        player.openInventory(inv);
    }

    private void toggleBlock(Player player, String[] args, boolean block) {
        if (args.length != 2) {
            player.sendMessage(prefix() + ChatColor.RED + "Use: /em " + (block ? "block" : "unblock") + " <player>");
            return;
        }
        OfflinePlayer target = Bukkit.getOfflinePlayer(args[1]);
        if (target.getUniqueId().equals(player.getUniqueId())) return;
        List<String> blocked = new ArrayList<>(mailData.getStringList("blocked." + player.getUniqueId()));
        String targetId = target.getUniqueId().toString();
        if (block && !blocked.contains(targetId)) blocked.add(targetId);
        if (!block) blocked.remove(targetId);
        mailData.set("blocked." + player.getUniqueId(), blocked);
        saveData();
        player.sendMessage(prefix() + ChatColor.GREEN + (block ? "Blocked " : "Unblocked ") + args[1] + ".");
    }

    private void reportPlayer(Player player, String[] args) {
        if (args.length < 3) {
            player.sendMessage(prefix() + ChatColor.RED + "Use: /em report <player> <reason>");
            return;
        }
        String report = System.currentTimeMillis() + "|" + player.getName() + "|" + args[1] + "|"
                + String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length));
        List<String> reports = new ArrayList<>(mailData.getStringList("reports"));
        reports.add(report);
        mailData.set("reports", reports);
        saveData();
        player.sendMessage(prefix() + ChatColor.GREEN + "Report sent to staff.");
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (online.hasPermission("endermail.admin")) online.sendMessage(prefix() + ChatColor.RED + "Mail report: " + report);
        }
    }

    private void mailboxCommand(Player player, String[] args) {
        if (args.length < 2 || !args[1].equalsIgnoreCase("place")) {
            player.sendMessage(prefix() + ChatColor.YELLOW + "Use /em mailbox place while looking at a solid block.");
            return;
        }
        Block target = player.getTargetBlockExact(5);
        if (target == null || !target.getType().isSolid()) {
            player.sendMessage(prefix() + ChatColor.RED + "Look at a solid block first.");
            return;
        }
        Block place = target.getRelative(BlockFace.UP);
        if (!place.getType().isAir()) {
            player.sendMessage(prefix() + ChatColor.RED + "There is no space above that block.");
            return;
        }
        place.setType(Material.BARREL);
        if (place.getState() instanceof TileState tile) {
            tile.getPersistentDataContainer().set(mailboxOwnerKey, PersistentDataType.STRING, player.getUniqueId().toString());
            tile.update(true, false);
        }
        player.sendMessage(prefix() + ChatColor.GREEN + "Personal mailbox placed.");
    }

    @EventHandler
    public void onMailboxUse(PlayerInteractEvent event) {
        if (event.getClickedBlock() == null || !event.getAction().isRightClick()) return;
        if (!(event.getClickedBlock().getState() instanceof TileState tile)) return;
        String owner = tile.getPersistentDataContainer().get(mailboxOwnerKey, PersistentDataType.STRING);
        if (owner == null) return;
        event.setCancelled(true);
        Player player = event.getPlayer();
        if (!owner.equals(player.getUniqueId().toString()) && !player.hasPermission("endermail.admin")) {
            player.sendMessage(prefix() + ChatColor.RED + "This mailbox belongs to another player.");
            return;
        }
        openInbox(player);
    }

    @EventHandler
    public void onMailboxBreak(BlockBreakEvent event) {
        if (!(event.getBlock().getState() instanceof TileState tile)) return;
        String owner = tile.getPersistentDataContainer().get(mailboxOwnerKey, PersistentDataType.STRING);
        if (owner != null && !owner.equals(event.getPlayer().getUniqueId().toString())
                && !event.getPlayer().hasPermission("endermail.admin")) event.setCancelled(true);
    }

    private int countMail(UUID uuid) {
        ConfigurationSection section = mailData.getConfigurationSection("parcels." + uuid);
        return section == null ? 0 : section.getKeys(false).size();
    }

    private double balance(UUID uuid) {
        String key = "balances." + uuid;
        if (!balanceData.contains(key)) {
            balanceData.set(key, getConfig().getDouble("economy.starting-balance", 100.0));
            saveBalances();
        }
        return balanceData.getDouble(key);
    }

    private void setBalance(UUID uuid, double amount) {
        balanceData.set("balances." + uuid, Math.max(0.0, amount));
        saveBalances();
    }

    private void saveData() {
        try {
            if (!getDataFolder().exists()) getDataFolder().mkdirs();
            mailData.save(mailFile);
            balanceData.save(balanceFile);
        } catch (IOException ex) {
            getLogger().severe("Could not save EnderMail data: " + ex.getMessage());
        }
    }

    private void saveBalances() {
        try {
            if (!getDataFolder().exists()) getDataFolder().mkdirs();
            balanceData.save(balanceFile);
        } catch (IOException ex) {
            getLogger().severe("Could not save balances.yml: " + ex.getMessage());
        }
    }

    private String prefix() {
        return ChatColor.translateAlternateColorCodes('&', getConfig().getString("messages.prefix", "&8[&5EnderMail&8] "));
    }

    private String currency() {
        return getConfig().getString("economy.currency-name", "Coins");
    }

    private String money(double amount) {
        return String.format(java.util.Locale.US, "%.2f", amount);
    }

    private void sendHelp(Player player) {
        player.sendMessage(ChatColor.DARK_PURPLE + "" + ChatColor.BOLD + "EnderMail Commands");
        player.sendMessage(ChatColor.LIGHT_PURPLE + "/em " + ChatColor.GRAY + "- Open your mailbox");
        player.sendMessage(ChatColor.LIGHT_PURPLE + "/em send <player> <message> " + ChatColor.GRAY + "- Send a parcel");
        player.sendMessage(ChatColor.LIGHT_PURPLE + "/em balance " + ChatColor.GRAY + "- Check wallet");
        player.sendMessage(ChatColor.LIGHT_PURPLE + "/em pay <player> <amount> " + ChatColor.GRAY + "- Transfer coins");
        player.sendMessage(ChatColor.LIGHT_PURPLE + "/em compose <player> [message] " + ChatColor.GRAY + "- Compose item parcel GUI");
        player.sendMessage(ChatColor.LIGHT_PURPLE + "/em sent " + ChatColor.GRAY + "- View sent parcels");
        player.sendMessage(ChatColor.LIGHT_PURPLE + "/em archive " + ChatColor.GRAY + "- View claimed parcel history");
        player.sendMessage(ChatColor.LIGHT_PURPLE + "/em unread " + ChatColor.GRAY + "- View unread parcels");
        player.sendMessage(ChatColor.LIGHT_PURPLE + "/em mailbox place " + ChatColor.GRAY + "- Place personal mailbox");
        player.sendMessage(ChatColor.LIGHT_PURPLE + "/em block|unblock <player> " + ChatColor.GRAY + "- Block/unblock mail");
        player.sendMessage(ChatColor.LIGHT_PURPLE + "/em report <player> <reason> " + ChatColor.GRAY + "- Report abuse");
    }
}

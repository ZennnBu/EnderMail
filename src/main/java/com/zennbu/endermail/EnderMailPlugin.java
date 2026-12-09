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
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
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

public final class EnderMailPlugin extends JavaPlugin implements Listener, CommandExecutor {
    private static final String GUI_TITLE = ChatColor.DARK_PURPLE + "EnderMail " + ChatColor.GRAY + "• Inbox";
    private File mailFile;
    private File balanceFile;
    private YamlConfiguration mailData;
    private YamlConfiguration balanceData;
    private NamespacedKey mailIdKey;
    private NamespacedKey parcelEntityKey;
    private NamespacedKey mailboxOwnerKey;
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
        Bukkit.getPluginManager().registerEvents(this, this);
        if (getCommand("em") != null) getCommand("em").setExecutor(this);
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
        if (args.length == 0 || args[0].equalsIgnoreCase("inbox")) {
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
        String path = "parcels." + recipient.getUniqueId() + "." + id;
        mailData.set(path + ".sender", sender.getName());
        mailData.set(path + ".message", message);
        mailData.set(path + ".sent-at", System.currentTimeMillis());
        saveData();

        sender.sendMessage(prefix() + ChatColor.GREEN + "Your parcel has been dispatched! " + ChatColor.GRAY
                + "(Postage: " + money(postage) + " " + currency() + ")");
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
            lore.add(ChatColor.DARK_GRAY + " ");
            lore.add(ChatColor.YELLOW + "Message preview:");
            lore.add(ChatColor.WHITE + (message.length() > 42 ? message.substring(0, 42) + "..." : message));
            lore.add(ChatColor.GREEN + "Click to open and collect");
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
        if (!GUI_TITLE.equals(event.getView().getTitle())) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        ItemStack clicked = event.getCurrentItem();
        if (clicked == null || !clicked.hasItemMeta()) return;
        String id = clicked.getItemMeta().getPersistentDataContainer().get(mailIdKey, PersistentDataType.STRING);
        if (id == null) return;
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
        String base = "parcels." + player.getUniqueId() + "." + id;
        if (!mailData.contains(base)) {
            player.sendMessage(prefix() + ChatColor.RED + "This parcel does not belong to you.");
            return;
        }
        String from = mailData.getString(base + ".sender", "Unknown");
        String message = mailData.getString(base + ".message", "");
        player.closeInventory();
        player.sendMessage(prefix() + ChatColor.LIGHT_PURPLE + "Parcel from " + from + ": " + ChatColor.WHITE + message);
        player.playSound(player.getLocation(), Sound.ITEM_BUNDLE_DROP_CONTENTS, 0.8f, 1.1f);
        mailData.set(base, null);
        removeParcelDisplay(id);
        saveData();
        openInbox(player);
    }

    private void spawnParcelDisplay(Player recipient, String id) {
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
                if (!carrier.isValid() || !recipient.isOnline() || !recipient.getWorld().equals(world) || ticks++ > 240) {
                    carrier.remove();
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
    }
}

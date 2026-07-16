package dev.tokasen.easyplaceprotocol;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.ProtocolManager;
import com.comphenix.protocol.events.ListenerPriority;
import com.comphenix.protocol.events.PacketAdapter;
import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.events.PacketEvent;
import com.comphenix.protocol.utility.StreamSerializer;
import com.comphenix.protocol.wrappers.BlockPosition;
import com.comphenix.protocol.wrappers.MovingObjectPositionBlock;
import com.comphenix.protocol.wrappers.nbt.NbtCompound;
import com.comphenix.protocol.wrappers.nbt.NbtFactory;
import org.bukkit.Axis;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Orientable;
import org.bukkit.block.data.type.Bed;
import org.bukkit.block.data.type.Chest;
import org.bukkit.block.data.type.Comparator;
import org.bukkit.block.data.type.Repeater;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.bukkit.util.Vector;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Server-side implementation of the Carpet AccurateBlockPlacement protocol, NMS-free so a single
 * jar runs on every version ProtocolLib supports (1.20 → latest). ProtocolLib intercepts the
 * placement packet to decode the offset encoded in the hit vector; Bukkit Plugin Messaging carries
 * the {@code carpet:hello} handshake — legacy varint framing up to 1.20.1, {@link CarpetHelloCodec}
 * NBT from 1.20.2 (legacy bytes would disconnect 1.20.2+ Carpet-mod clients). Litematica never
 * reads the payload: any packet on the channel makes easyPlace AUTO resolve to protocol V2.
 */
public class EasyPlaceProtocol extends JavaPlugin implements Listener, PluginMessageListener {

    /** The plugin-message / custom-payload channel used by the Carpet handshake. */
    private static final String CARPET_HELLO = "carpet:hello";

    /** Version string reported in the carpet HI packet. */
    private static final String PLUGIN_BRAND = "SPIGOT-ABP";

    private final Map<Player, PacketData> playerPacketDataHashMap = new HashMap<>();

    /** True on MC 1.20.2+ (NBT carpet:hello format). */
    private boolean modernHello;

    @Override
    public void onEnable() {
        getLogger().info("SpigotEasyPlaceProtocol loaded!");

        modernHello = CarpetHelloCodec.isModernWireFormat(getServer().getBukkitVersion());
        getLogger().info("carpet:hello format: " + (modernHello ? "NBT (1.20.2+)" : "legacy varint"));

        ProtocolManager protocolManager = ProtocolLibrary.getProtocolManager();
        protocolManager.addPacketListener(new PacketAdapter(this, ListenerPriority.NORMAL, PacketType.Play.Client.USE_ITEM_ON) {
            @Override
            public void onPacketReceiving(final PacketEvent event) {
                onBlockBuildPacket(event);
            }
        });

        // The carpet:hello handshake travels over the plugin-messaging channel instead of raw
        // custom-payload packets, which keeps this plugin completely version-independent.
        getServer().getMessenger().registerOutgoingPluginChannel(this, CARPET_HELLO);
        getServer().getMessenger().registerIncomingPluginChannel(this, CARPET_HELLO, this);

        getServer().getPluginManager().registerEvents(this, this);
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        try {
            byte[] hello = modernHello ? CarpetHelloCodec.writeHello(PLUGIN_BRAND) : writeLegacyHello();
            event.getPlayer().sendPluginMessage(this, CARPET_HELLO, hello);
        } catch (IOException ignored) {}
    }

    /** Legacy (≤1.20.1) HI payload: varint 69 + version string. */
    private byte[] writeLegacyHello() throws IOException {
        ByteArrayOutputStream rawData = new ByteArrayOutputStream();
        DataOutputStream outputStream = new DataOutputStream(rawData);
        StreamSerializer.getDefault().serializeVarInt(outputStream, 69);
        StreamSerializer.getDefault().serializeString(outputStream, PLUGIN_BRAND);
        return rawData.toByteArray();
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        playerPacketDataHashMap.remove(event.getPlayer());
    }

    /** Answers a carpet HELLO (only Carpet-mod clients send one) with the accurateBlockPlacement rule. */
    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!CARPET_HELLO.equals(channel)) {
            return;
        }
        try {
            if (modernHello) {
                if (CarpetHelloCodec.isHello(message)) {
                    player.sendPluginMessage(this, CARPET_HELLO, CarpetHelloCodec.writeRules());
                }
            } else {
                onLegacyPluginMessage(player, message);
            }
        } catch (IOException ignored) {}
    }

    /** Legacy (≤1.20.1): varint 420 → reply varint 1 + Rules list. */
    private void onLegacyPluginMessage(Player player, byte[] message) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(message));
        if (StreamSerializer.getDefault().deserializeVarInt(in) != 420) {
            return;
        }

        NbtCompound abpRule = NbtFactory.ofCompound("Rules", List.of(
                NbtFactory.of("Value", "true"),
                NbtFactory.of("Manager", "carpet"),
                NbtFactory.of("Rule", "accurateBlockPlacement")
        ));
        ByteArrayOutputStream rawData = new ByteArrayOutputStream();
        DataOutputStream outputStream = new DataOutputStream(rawData);
        StreamSerializer.getDefault().serializeVarInt(outputStream, 1);
        StreamSerializer.getDefault().serializeCompound(outputStream, abpRule);
        player.sendPluginMessage(this, CARPET_HELLO, rawData.toByteArray());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBuildEvent(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        PacketData packetData = playerPacketDataHashMap.get(player);
        if (packetData == null) {
            return;
        }

        BlockPosition packetBlock = packetData.block();
        Block block = event.getBlock();
        if (packetBlock.getX() != block.getX() || packetBlock.getY() != block.getY() || packetBlock.getZ() != block.getZ()) {
            playerPacketDataHashMap.remove(player);
            return;
        }

        accurateBlockProtocol(event, packetData.protocolValue());
        playerPacketDataHashMap.remove(player);
    }

    private void accurateBlockProtocol(BlockPlaceEvent event, int protocolValue) {
        Player player = event.getPlayer();
        Block block = event.getBlock();
        Block clickedBlock = event.getBlockAgainst();
        BlockData blockData = block.getBlockData();
        BlockData clickBlockData = clickedBlock.getBlockData();

        if (blockData instanceof Bed) {
            return;
        }

        if (blockData instanceof Directional directional) {
            int facingIndex = protocolValue & 0xF;
            if (facingIndex == 6) {
                directional.setFacing(directional.getFacing().getOppositeFace());
            } else if (facingIndex <= 5) {
                Set<BlockFace> validFaces = directional.getFaces();
                BlockFace face = switch (facingIndex) {
                    case 0 -> BlockFace.DOWN;
                    case 1 -> BlockFace.UP;
                    case 2 -> BlockFace.NORTH;
                    case 3 -> BlockFace.SOUTH;
                    case 4 -> BlockFace.WEST;
                    case 5 -> BlockFace.EAST;
                    default -> null;
                };
                if (validFaces.contains(face)) {
                    directional.setFacing(face);
                }
            }

            //Merge chests if needed.
            if (blockData instanceof Chest chest) {
                //Make sure we don't rotate a "half-double" chest!
                chest.setType(Chest.Type.SINGLE);
                BlockFace left = rotateCW(chest.getFacing());
                // Handle clicking on a chest in the world.
                if (!clickedBlock.equals(block) && clickBlockData.getMaterial() == chest.getMaterial()) {
                    Chest clickChest = (Chest) clickBlockData;
                    if (clickChest.getType() == Chest.Type.SINGLE && chest.getFacing() == clickChest.getFacing()) {
                        BlockFace relation = block.getFace(clickedBlock);
                        if (left == relation) {
                            chest.setType(Chest.Type.LEFT);
                        } else if (left.getOppositeFace() == relation) {
                            chest.setType(Chest.Type.RIGHT);
                        }
                    }
                // Handle placing a chest normally.
                } else if (!player.isSneaking()) {
                    BlockData leftBlock = block.getRelative(left).getBlockData();
                    BlockData rightBlock = block.getRelative(left.getOppositeFace()).getBlockData();
                    if (leftBlock.getMaterial() == chest.getMaterial() &&
                            ((Chest) leftBlock).getType() == Chest.Type.SINGLE &&
                            ((Chest) leftBlock).getFacing() == chest.getFacing()) {
                        chest.setType(Chest.Type.LEFT);
                    } else if (rightBlock.getMaterial() == chest.getMaterial() &&
                            ((Chest) rightBlock).getType() == Chest.Type.SINGLE &&
                            ((Chest) rightBlock).getFacing() == chest.getFacing()) {
                        chest.setType(Chest.Type.RIGHT);
                    }
                }
            } else if (blockData instanceof Stairs) {
                ((Stairs) blockData).setShape(handleStairs(block, (Stairs) blockData));
            }
        } else if (blockData instanceof Orientable orientable) {
            Set<Axis> validAxes = orientable.getAxes();
            Axis axis = switch (protocolValue % 3) {
                case 0 -> Axis.X;
                case 1 -> Axis.Y;
                case 2 -> Axis.Z;
                default -> null;
            };
            if (validAxes.contains(axis)) {
                assert axis != null;
                orientable.setAxis(axis);
            }
        }

        protocolValue &= 0xFFFFFFF0;
        if (protocolValue >= 16) {
            if (blockData instanceof Repeater repeater) {
                int delay = protocolValue / 16;
                if (delay >= repeater.getMinimumDelay() && delay <= repeater.getMaximumDelay()) {
                    repeater.setDelay(delay);
                }
            } else if (protocolValue == 16) {
                if (blockData instanceof Comparator comparator) {
                    comparator.setMode(Comparator.Mode.SUBTRACT);
                } else if (blockData instanceof Bisected bisected) {
                    bisected.setHalf(Bisected.Half.TOP);
                }
            }
        }

        if (block.canPlace(blockData)) {
            block.setBlockData(blockData);
        } else {
            event.setCancelled(true);
        }
    }

    private BlockFace rotateCW(BlockFace in) {
        BlockFace out;
        switch (in) {
            case NORTH -> out = BlockFace.EAST;
            case WEST -> out = BlockFace.NORTH;
            case SOUTH -> out = BlockFace.WEST;
            case EAST -> out = BlockFace.SOUTH;
            default -> out = in;
        }
        return out;
    }

    private Stairs.Shape handleStairs(Block block, Stairs stairs) {
        Bisected.Half half = stairs.getHalf();
        BlockFace backFace = stairs.getFacing();
        BlockFace frontFace = backFace.getOppositeFace();
        BlockFace rightFace = rotateCW(backFace);
        BlockFace leftFace = rightFace.getOppositeFace();
        Stairs backStairs = block.getRelative(backFace).getBlockData() instanceof Stairs ? (Stairs) block.getRelative(backFace).getBlockData() : null;
        Stairs frontStairs = block.getRelative(frontFace).getBlockData() instanceof Stairs ? (Stairs) block.getRelative(frontFace).getBlockData() : null;
        Stairs leftStairs = block.getRelative(leftFace).getBlockData() instanceof Stairs ? (Stairs) block.getRelative(leftFace).getBlockData() : null;
        Stairs rightStairs = block.getRelative(rightFace).getBlockData() instanceof Stairs ? (Stairs) block.getRelative(rightFace).getBlockData() : null;

        if ((backStairs != null && backStairs.getHalf() == half && backStairs.getFacing() == leftFace) &&
                !(rightStairs != null && rightStairs.getHalf() == half && rightStairs.getFacing() == backFace)) {
            return Stairs.Shape.OUTER_LEFT;
        } else if ((backStairs != null && backStairs.getHalf() == half && backStairs.getFacing() == rightFace) &&
                !(leftStairs != null && leftStairs.getHalf() == half && leftStairs.getFacing() == backFace)) {
            return Stairs.Shape.OUTER_RIGHT;
        } else if ((frontStairs != null && frontStairs.getHalf() == half && frontStairs.getFacing() == leftFace) &&
                !(leftStairs != null && leftStairs.getHalf() == half && leftStairs.getFacing() == backFace)) {
            return Stairs.Shape.INNER_LEFT;
        } else if ((frontStairs != null && frontStairs.getHalf() == half && frontStairs.getFacing() == rightFace) &&
                !(rightStairs != null && rightStairs.getHalf() == half && rightStairs.getFacing() == backFace)) {
            return Stairs.Shape.INNER_RIGHT;
        } else {
            return Stairs.Shape.STRAIGHT;
        }

    }

    private void onBlockBuildPacket(final PacketEvent event) {
        Player player = event.getPlayer();
        PacketContainer packet = event.getPacket();
        MovingObjectPositionBlock clickInformation = packet.getMovingBlockPositions().read(0);
        BlockPosition blockPosition = clickInformation.getBlockPosition();
        Vector posVector = clickInformation.getPosVector();

        double relativeX = posVector.getX() - blockPosition.getX();

        if (relativeX < 2) {
            playerPacketDataHashMap.remove(player);
            return;
        }
        int protocolValue = ((int) relativeX - 2) / 2;
        playerPacketDataHashMap.put(player, new PacketData(clickInformation.getBlockPosition(), protocolValue));
        int relativeInt = (int) relativeX;
        relativeX -= (relativeInt / 2) * 2; //Remove the largest multiple of 2.
        posVector.setX(relativeX + blockPosition.getX());
        clickInformation.setPosVector(posVector);
        packet.getMovingBlockPositions().write(0, clickInformation);
    }
}

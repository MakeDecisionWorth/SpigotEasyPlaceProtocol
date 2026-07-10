# SpigotEasyPlaceProtocol
An implementation of the Carpet Accurate Block Placement Protocol for Spigot/Paper-based servers.
Adds support for FlexibleBlockPlacement from Tweakeroo and easyPlace from Litematica. Never place pistons, observers, or stairs wrong again!

Uses ProtocolLib and is compatible with Paper (and Spigot) 1.20 and newer. A single jar works across
every supported version — the plugin contains no NMS/version-specific code: block placement is handled
through the Bukkit API, block-placement packets are read via ProtocolLib, and the `carpet:hello`
handshake is carried over Bukkit Plugin Messaging.

# How to install
First of all make sure to install ProtocolLib: https://www.spigotmc.org/resources/protocollib.1997/  
Then just download the plugin and drop it in your "plugins" folder, no configuration needed. https://github.com/shou692199/SpigotEasyPlaceProtocol/releases

**For Litematica**: Make sure easyPlaceProtocolVersion is set to "Version 2", then build with easyPlace like normal.  
**For Tweakeroo**: Make sure carpetAccuratePlacementProtocol is set to "true", you can then enable and use Flexible Block Placement.

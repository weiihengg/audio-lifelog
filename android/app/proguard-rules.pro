# Add project-specific ProGuard rules here.
# v0.0.1 ships with minifyEnabled=false; keep this file as the scaffold hook.

# Keep optional Nothing OS Glyph Matrix SDK classes when linked locally for reflection.
-dontwarn com.nothing.ketchum.**
-keep class com.nothing.ketchum.** { *; }

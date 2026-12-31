# Protobuf-lite leest velden via reflectie op naam.
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite { <fields>; }
# Bouncy Castle verwijst naar optionele klassen die op Android niet bestaan.
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**

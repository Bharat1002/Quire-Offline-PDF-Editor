# Quire: Offline PDF Editor — Minimal, Empirically Verified R8 Full Mode Rules
# Add ONLY rules verified necessary by Release Smoke Tests (no blanket keep-all rules!).

# Kotlinx Serialization (QuireRoute & pending output sidecar metadata)
-keepattributes *Annotation*, InnerClasses
-keep class com.quire.pdf.core.model.QuireRoute** { *; }
-keep class com.quire.pdf.core.common.PendingMetadataDto** { *; }

# PDFBox-Android (Minimal entry & reflection-loaded filter/security classes)
-keep class com.tom_roush.pdfbox.android.PDFBoxResourceLoader { *; }
-keep class com.tom_roush.pdfbox.filter.FilterFactory { *; }
-keep class * extends com.tom_roush.pdfbox.filter.Filter { <init>(...); }
-keep class * extends com.tom_roush.pdfbox.pdmodel.encryption.SecurityHandler { *; }
-keep class org.bouncycastle.jce.provider.BouncyCastleProvider { *; }
-keepclassmembers class * extends java.security.Provider { *; }
-dontwarn org.apache.commons.logging.**
-dontwarn org.bouncycastle.jsse.**
-dontwarn org.bouncycastle.pqc.**
# Optional JPEG2000 plugin referenced dynamically by PDFBox JPXFilter
-dontwarn com.gemalto.jp2.**

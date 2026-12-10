# Remove unreachable Classic code without rewriting Studio's experimental media pipeline.
-dontoptimize
-dontobfuscate
-checkdiscard class org.libreframe.app.MainActivity
-checkdiscard class org.libreframe.app.ExportService
-checkdiscard class org.libreframe.app.GalleryDeliveryService

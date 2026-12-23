# JavaScript bridge used by the FoodDesk web screens
-keepclassmembers class pk.wsnex.fooddesk.BtBridge { @android.webkit.JavascriptInterface <methods>; }
-keepattributes JavascriptInterface
# WorkManager worker is created by class name
-keep class pk.wsnex.fooddesk.NoticeWorker { <init>(...); }

# חיפוש עבודה: אפליקציית אנדרואיד

Capacitor. הקוד של האפליקציה ארוז בתוך קובץ ההתקנה (`www`, מוכן על ידי `קוד/אפליקציה אנדרואיד/הכנת האפליקציה.py`). בא מ"אימון אופניים".
קוד נייטיב (`android/app/src/main/java/io/github/nadavbenmenan/avoda/`):
- `PhonePlugin.java` (`Capacitor.Plugins.Phone`): מראה וגיבוי, התקנת עדכון, ייצוא, הקראה (`Speech.java`), מה מתנגן (`MediaListener`), מסך דולק,
  גישה לכל הקבצים (`filesOk`/`filesAccess`) וקריאה מההורדות (`readDownload`: הרכיבות של "אימון אופניים").
- `AlarmPlugin.java`, `Alarms.java`, `AlarmReceiver`, `AlarmStopReceiver`, `BootReceiver`: טיימר כשעון מעורר.
- בנייה: GitHub Actions (`.github/workflows/build.yml`) עם המפתח מהסודות `KEYSTORE_B64` ו-`KEYSTORE_PASSWORD`. המפתח ב-`keys/` (לא בגיט, לא למחוק).

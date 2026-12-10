# PR 2 — רק תיקונים נוספים
הנחת בסיס: PR2 המקורי כבר בקומיטים מקומיים, ותיקוני PR1 כבר הוכנסו לפרויקט.
**להחליף רק שני קבצים מלאים:** 
- src/Controller/QuestionAdminController.java — החלפה: טיפול בחריגת ולידציה ללא הודעה, תוך שמירת תיקוני PR1.
- Test/Tests/QuestionAdminControllerTest.java — החלפה: בדיקת רגרסיה לתרחיש, תוך שמירת תיקוני PR1.
אין להחליף QuestionAdminService, QuestionAdminServiceTest, OfriTestSupport או QuestionAdminControllerTestAccess; הם כבר נמצאים בפרויקט לפי המצב שתיארת.
Commit אחד:
```
fix(admin): handle message-less validation errors and add regression coverage
```
אם תיקוני PR1 עדיין לא בקומיט, אפשר לבצע קומיט משותף עם תיקון PR2:
```
fix(admin): address review feedback and cover validation failure recovery
```
לאחר בדיקות, בצעי Push לענף המקור של PR1 הפתוח. כל הקומיטים המקומיים של אותו ענף (כולל PR2 הקודם) ייכנסו ל־PR הפתוח. אין ליצור PR נוסף ואין לבצע force push. המתיני לאישור ומיזוג.
תלויות: מגי — Auth/Login/QuestionRepository, עדי — AdminSession; OfriTestSupport הקיים תלוי גם ב־GameResult.

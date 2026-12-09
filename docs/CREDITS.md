# اعتبارات و مجوزها — CREDITS

SedaType (صداتایپ) تحت مجوز **GNU GPL-3.0-or-later** منتشر می‌شود
(متن کامل در فایل `LICENSE` ریشه پروژه). انتخاب این مجوز به‌خاطر
وابستگی‌های زیر است که خودشان GPL-3.0-or-later هستند.

## tinyasr — موتور تشخیص گفتار آفلاین

- پروژه: https://github.com/dkaraush/tinyasr
- نویسنده: Dmitry Karaush (توسعه‌دهنده تلگرام)
- مجوز: GPL-3.0-or-later — شامل فایل‌های مدل در پوشه `models/`
- نسخه استفاده‌شده: commit `9511b37225efa610c9b7c7740d735c81f3fd03aa`
- نحوه استفاده در SedaType:
  - در CI از سورس ساخته می‌شود (C API) و با بریج JNI ما
    (`app/src/main/cpp/tinyasr_jni.c`) به `libtinyasr_jni.so` تبدیل
    می‌شود؛ باینری در مخزن commit نمی‌شود.
  - مدل فارسی+انگلیسی `en-fa` (Zipformer2، حدود ۶۰ میلیون پارامتر،
    خطای کلمه فارسی ۵٫۸۷٪ روی FLEURS) و فایل `silero_vad.onnx` در
    زمان اجرا از مخزن رسمی tinyasr دانلود می‌شوند:
    - https://raw.githubusercontent.com/dkaraush/tinyasr/main/models/en-fa.tzf.gz
      (۳۰٬۱۱۱٬۶۳۱ بایت)
    - https://raw.githubusercontent.com/dkaraush/tinyasr/main/models/silero_vad.onnx.gz
      (۱٬۹۳۶٬۸۶۱ بایت)
- مدل‌ها عمدتاً روی داده YODAS v3 (مجوز CC BY 3.0) آموزش دیده‌اند.

## Silero VAD

- تشخیص فعالیت صوتی (Voice Activity Detection) داخل tinyasr از
  Silero VAD استفاده می‌کند — مجوز MIT.
  https://github.com/snakers4/silero-vad

## الگوی ادغام اندروید

- پروژه متن‌باز **SayType** (https://github.com/CyberRhythm/SayType،
  مجوز GPL-3.0) اولین کیبورد فارسیِ مبتنی بر tinyasr بود؛ دستور
  ساخت کراس‌پلتفرم (Rust + NDK clang + لینک JNI) در ورک‌فلوی ما از
  الگوی اثبات‌شده همان پروژه گرفته شده است. کد JNI و کاتلین
  SedaType مستقل نوشته شده‌اند.

## حالت آنلاین

- حالت «آنلاین» از سرویس تشخیص گفتار خودِ اندروید
  (`android.speech.SpeechRecognizer`، زبان fa-IR) استفاده می‌کند و
  هیچ کد یا داده‌ای از شخص ثالث ندارد؛ پک زبان سیستم توسط
  اندروید/گوگل مدیریت می‌شود.

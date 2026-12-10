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

## پکیج‌های آفلاین اضافی (نسخه ۰٫۴)

از ۰٫۴، کاربر می‌تواند پک‌های زیر را داخل اپ دانلود کند؛ هیچ‌کدام
داخل APK نیستند و فقط با انتخاب کاربر دانلود می‌شوند.

### sherpa-onnx — زمان‌اجرای شنوا و نمترون

- پروژه: https://github.com/k2-fsa/sherpa-onnx — مجوز **Apache-2.0**
  (ONNX Runtime زیرین: MIT)
- نسخه 2.0.4؛ AAR رسمی در CI دانلود و classes.jar و فایل‌های .so آن
  استخراج می‌شود؛ باینری در مخزن commit نمی‌شود.

### Shenava-Koochik v1.5 RNNT — مدل شنوا

- https://huggingface.co/Reza2kn/Shenava-Koochik-v1.5-RNNT-sherpa-onnx
- مجوز مدل: **Apache-2.0** — فایل‌های int8 (مجموع ۱۳۶٬۷۱۹٬۸۵۶ بایت)

### Nemotron-ASR-Streaming-Farsi — مدل نمترون

- https://huggingface.co/mentisialog/sherpa-onnx-nemotron-asr-streaming-farsi-1120ms-int8
  (بالادست: mehdi-hf/nemotron-asr-streaming-farsi)
- مجوز مدل: **OpenMDW-1.1** (مجوز سفارشی NVIDIA).
  **مدل Nemotron تحت مجوز OpenMDW-1.1 است؛ برای استفاده تجاری
  شرایط آن را بخوانید.**
- فایل‌های int8 (مجموع ۶۶۶٬۵۸۲٬۳۵۶ بایت)

### whisper.cpp — زمان‌اجرای ویس‌پر

- پروژه: https://github.com/ggml-org/whisper.cpp — مجوز **MIT**
- نسخه v1.7.6؛ در CI از سورس به‌صورت استاتیک ساخته و با بریج JNI ما
  (`app/src/main/cpp/whisper_jni.cpp`) به `libwhisper_jni.so` می‌رسد.

### givia/whisper-large-v3-turbo-persian — مدل ویس‌پر فارسی

- https://huggingface.co/givia/whisper-large-v3-turbo-persian
- مجوز مدل: **CC-BY-4.0** — استفاده با ذکر منبع مجاز است:
  «مدل whisper-large-v3-turbo-persian ساخته givia، تحت CC-BY-4.0»
- فایل GGML q5_0 مورد استفاده از مخزن pejmans21:
  https://huggingface.co/pejmans21/whisper-large-v3-turbo-persian-ggml
  (۵۷۴٬۰۴۱٬۱۹۵ بایت)

### Nimruz/Nava — مدل ناوا

- https://huggingface.co/Nimruz/Nava-ggml — مجوز **MIT**
  (GGML q5_0، ۵۷۴٬۰۴۱٬۱۹۵ بایت)

### Vosk — موتور و مدل فارسی

- پروژه: https://github.com/alphacep/vosk-api — مجوز **Apache-2.0**
- کتابخانه اندروید رسمی `com.alphacephei:vosk-android` از Maven Central
- مدل `vosk-model-small-fa-0.42` از https://alphacephei.com/vosk/models
  (۵۳٬۴۳۱٬۲۲۰ بایت) — مجوز مدل: **Apache-2.0**

## حالت آنلاین

- حالت «آنلاین» از سرویس تشخیص گفتار خودِ اندروید
  (`android.speech.SpeechRecognizer`، زبان fa-IR) استفاده می‌کند و
  هیچ کد یا داده‌ای از شخص ثالث ندارد؛ پک زبان سیستم توسط
  اندروید/گوگل مدیریت می‌شود.

## Internal Persian lexicon («فرهنگ لغت داخلی», v0.9.9)

`app/src/main/assets/fa_lexicon.txt.gz` (100,794 entries, 309,527
bytes gzipped) is built from the **Lilak** Persian spell-checking
dictionary by Mostafa Sedaghat Joo — the hunspell `fa_IR` wordlist
as distributed in the LibreOffice dictionaries repository
(`fa_IR/fa-IR.dic`, affix flags stripped, canonical forms kept) —
licensed under the **Apache License 2.0**
(<https://github.com/b00f/lilak>). No frequency/common-words list
is bundled: none with a clearly verifiable open license was
available, so correction ranking uses edit distance only and a
token is rewritten solely when a single candidate is unambiguous.

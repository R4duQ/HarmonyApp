# Legătura telefon → PC (telefonul cântă, PC-ul vede și controlează)

Telefonul cântă în căști (sau în difuzorul lui), iar un PC împerecheat cu Harmony arată live ce cântă și îl poate controla. E opusul lui Harmony Connect, unde muzica se aude pe PC și telefonul e telecomanda.

## Cum funcționează

- **Pornește singură.** Cât timp telefonul cântă (și încă 10 minute după o pauză), dacă un PC împerecheat e în aceeași rețea Wi-Fi, legătura se face fără niciun pas. Se oprește din **Play on → Show on your computer**.
- **Telefonul inițiază totul**, ca în restul Connect (un PC nu poate ajunge singur la un telefon):
  - trimite ce cântă (`/link/state`) la fiecare schimbare și, ca semn de viață, la fiecare 4 s;
  - ține deschisă o cerere (`/link/commands`) la care PC-ul răspunde imediat ce apeși ceva acolo;
  - la final trimite `/link/end`.
- **Pe PC**, bara de jos și Now Playing arată melodia telefonului cu eticheta „On Pixel 8”: copertă, titlu, timpul care curge, play/pauză, next/previous, seek, shuffle și repeat. Apăsarea se vede imediat; telefonul confirmă o clipă mai târziu.
  - Volumul, Bass, Mute și EQ de pe PC stau estompate: nu ele se aud.
  - Muzica pornită pe PC preia ecranul înapoi; telefonul cântă mai departe în căști.
- **Coada comună** merge pe aceeași legătură (aceleași rute ca în Connect): cu **Connect → Shared queue** pornit pe PC, coada telefonului apare în panoul Queue și poate fi editată de acolo (Play next, sus, jos, ștergere, redare).

## Biblioteca telefonului pe PC

- Cât e legat, telefonul își oferă biblioteca de pe serverul lui mic de fișiere (același care servește copertele), cu un **număr de versiune** trimis odată cu ce cântă. PC-ul o descarcă doar când versiunea se schimbă (melodie adăugată, ștearsă sau re-etichetată). 10.000 de melodii înseamnă sub 1,5 MB.
- Pe PC apare secțiunea **Phone** (cu numele telefonului și un punct verde cât e legat): **Songs**, **Albums**, **Artists**, cu căutare.
  - Un clic pe o melodie o pornește **pe telefon**, cu lista în care e ca și coadă (un album, un artist, rezultatele căutării).
  - **Play next** și **Add to queue** (la hover) o pun în coada telefonului; pe pagina unui album, **Play on phone** și **Play next**.
  - Copertele vin de la telefon, doar pentru rândurile care se văd.
- Când telefonul pleacă, lista rămâne pe PC, marcată „not linked now”; nimic nu pornește de acolo până revine.

## Regulile de siguranță

- O apăsare pe PC așteaptă telefonul cel mult 8 s; una mai veche nu mai e trimisă (un telefon care revine nu sare deodată trei melodii).
- Telefonul care revine cere „de unde suntem acum”: nimic apăsat înainte să se lege nu rulează.
- Fiecare apăsare are un număr; telefonul o face o singură dată, în ordine.
- PC-ul uită un telefon tăcut 9 s. Telefonul, după 20 s fără răspuns, caută PC-ul din nou în rețea, din ce în ce mai rar (până la un minut).
- Un PC mai vechi (fără legătură) răspunde 404, iar telefonul îl lasă în pace până la repornirea aplicației.
- Cât muzica merge pe PC prin Connect, legătura stă oprită: e un singur mod odată.

## Teste

- `core/remote`: `PhoneLinkTest` (11) și `PhoneLinkClientTest` (7), pe socket-uri reale: starea ajunge pe PC sub 300 ms, o apăsare ajunge pe telefon sub 300 ms, fiecare o singură dată, reconectare după repornirea PC-ului, refuz pentru telefoane neîmperecheate și PC-uri vechi.
- `core/remote`: `PhoneLibraryTest` (7): formatul compact, versiunea, descărcarea prin socket, comenzile de redare din bibliotecă.
- `desktop`: `PhoneLinkDeskTest` (5), cap-coadă: telefonul apare în bara PC-ului, butoanele de acolo ajung la el, muzica PC-ului preia ecranul, coada comună care urmează telefonul apare și se editează; biblioteca vine o dată, din nou doar la o versiune nouă, se redă pe telefon și rămâne vizibilă când telefonul pleacă.
- **Neverificat pe dispozitive.**

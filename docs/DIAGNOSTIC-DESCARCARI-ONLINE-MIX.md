# Descărcări și Online Mix în Harmony

Verificare din 12 decembrie 2026, pornind de la versiunea Android 211.

## Ce arată jurnalul

În liniile Harmony pentru descărcări și mix din 11 decembrie, aplicația a identificat melodia de pornire în aproximativ 1,2 secunde. A primit 25 de recomandări, a selectat 12 și a găsit 2 deja în bibliotecă. Într-o încercare ulterioară din același flux, Tidal a raportat că serverul era ocupat, Qobuz a întors HTTP 404, iar Amazon a cerut verificare în browser. Aplicația a revenit la Tidal după 5 și 15 secunde. Nu apare o încercare Deezer în acea secvență.

În același jurnal apar și HTTP 503, perioade în care motorul era ocupat și patru pregătiri FLAC reușite prin Qobuz, în aproximativ 22–68 de secunde. Jurnalul nu identifică exact pasul la care s-a oprit ultima descărcare manuală. Cele două funcții folosesc același motor pentru SpotiFLAC, deci o problemă la furnizori le poate afecta pe ambele.

## Ce s-a corectat

| Problemă găsită | Comportamentul versiunii de test |
|---|---|
| Identificatorii Qobuz și Tidal se puteau pierde între căutare, coadă și reluare. | Se păstrează identificatorii înregistrării alese. Căutarea verifică versiunea și durata, iar coada citește în continuare cererile vechi. |
| Deezer 1.3.12 declară calitatea `flac` fără câmpul `kind`. Filtrul o sărea. | Motorul acceptă opțiunea și verifică fișierul audio înainte de folosire. |
| O sursă ocupată putea ține motorul blocat în reîncercări. | Pentru FLAC și MP3, Harmony încearcă celelalte surse SpotiFLAC disponibile și respectă pauza sursei ocupate inclusiv între piese. |
| O verificare putea bloca alte melodii sau înlocui piesa așteptată de utilizator. | Mixul și cererea manuală au reluări separate. Când o altă sursă a răspuns pentru piesa respectivă, coada poate continua cu următoarea. „Cere din nou” reia lucrul și când sesiunea se confirmă fără browser. |
| O întrerupere sau epuizarea recomandărilor putea lăsa mixul în pregătire. | O descărcare manuală are prioritate. Lipsa conexiunii, a spațiului sau a permisiunii pentru date mobile pune pregătirea în așteptare. Când nu mai sunt recomandări utilizabile, mixul poate continua din bibliotecă. |
| Două cereri pentru aceeași piesă puteau reutiliza același director înainte de finalizarea salvării. | Fișierul validat primește un director propriu până la import. În cache se publică doar fișiere complete. Piesele pregătite și cele din coada de redare sunt protejate la curățare. |

## Probă pe telefon

1. Folosește **Harmony Test** pe Wi-Fi. APK-ul ARM64 de depanare are identificatorul `com.harmony.app.downloadtest`, setări și sesiuni separate. Poate coexista cu Harmony. Biblioteca muzicală Android este comună, deci o piesă salvată permanent poate apărea în ambele aplicații.
2. În **Adaugă → Descarcă muzică → Melodii**, selectează **SpotiFLAC** și **FLAC CD**. Caută o melodie pe care ai dreptul să o descarci și care lipsește din bibliotecă. Folosește pentru probă folderul implicit. Confirmă că piesa se poate reda și după oprirea conexiunii.
3. Dacă apare o verificare, folosește **Deschide browserul**. Dacă Android cere aplicația pentru revenire, alege **Harmony Test**. Folosește **Am făcut-o, verifică iar** dacă pasul nu se reia automat, sau **Cere din nou** dacă lipsește pagina. În caz de blocaj există și **Verifică toate sursele**.
4. Reconectează Wi-Fi. În **Setări → Mixuri**, activează **Continuă online (experimental)** și alege **Mix din → Online**. Pentru a testa doar fișierele temporare, lasă dezactivată opțiunea **Păstrează melodiile ascultate de două ori**. Pornește un mix de la o piesă cunoscută. Modul **Combinat** alternează cu biblioteca locală.
5. Urmărește o recomandare care lipsește din bibliotecă. Verifică dacă intră în coada de redare și pornește. Fișierele temporare se află în cache-ul privat `online-mix`, cu limită de 1 GiB. Aplicația verifică să existe cel puțin 512 MiB liberi înainte de o nouă pregătire. O copie deja pregătită poate fi refolosită fără internet, cât timp rămâne în cache.

## Cum localizezi o oprire

În **Harmony Test → Setări → Jurnal de diagnostic** urmărește liniile de la ora probei. Pentru o piesă manuală urmărește același număr `job` de la `queued` până la rezultat. Pentru mix urmărește același identificator `video`.

| Ce apare | Semnificație |
|---|---|
| `DOWNLOAD` cu `origin=GET_MUSIC`, apoi `started` și `saved bytes=…` | Cererea manuală a intrat în coadă, s-a executat și s-a salvat. |
| `already_in_library` | Există deja o copie locală. |
| `source=…` cu `busy`, `retryMs` sau `skipped=busy` | Furnizorul cere o pauză. O altă sursă disponibilă poate răspunde între timp. |
| `verification_required` | Verifică sursa în ecranul de descărcări. |
| `ONLINE_MIX` cu `outcome=Ready` | Fișierul temporar a trecut validarea și este disponibil pentru redare. |
| `Held`, `NotVerified`, `TemporaryError`, `NotAvailable` sau `RejectedAudio` | Textul din paranteză arată motivul așteptării, al indisponibilității sau al respingerii fișierului. |

Dacă se repetă problema, sunt suficiente ora și liniile `DOWNLOAD`, `SEARCH` și `ONLINE_MIX` din jurul încercării. Elimină adresele de autentificare, codurile și orice date private.

## Ce s-a testat

| Verificare | Rezultat |
|---|---|
| Opt module Android și Kotlin, cu testele relansate fără rezultate din cache | 794 trecute din 801, zero eșecuri. Cele 7 omise compară interfața cu materiale video și caută FFmpeg în directoare Linux. |
| Modulul de descărcări, inclus în total | 477 din 477 trecute, inclusiv 9 teste de integrare pe Android 14 simulat. |
| Motorul nativ Mornye, separat | 24 de teste trecute, inclusiv cazuri de transfer și de verificare a sesiunii. |
| APK-ul de probă `Harmony-Test-arm64.apk` | Semnătură Android Debug v2 validă. Identificator separat, biblioteci ARM64 incluse, aliniere de 16 KiB verificată. |

SHA-256 pentru APK-ul de probă din 12 decembrie 2026

`F011A37CC3309ED8D9E85A4DCB99B322D05AEC8FB7F92641B269B05BAE364AE7`

Testul de catalog a primit de la YouTube Music câte 10 rezultate pentru patru căutări și câte 25 de recomandări pentru două cereri radio. Testele Android au reprodus răspunsurile furnizorilor cu fișiere FLAC generate local. Au verificat inclusiv eșantioanele audio după salvarea în MediaStore simulat, eliminarea unei scrieri eșuate, reutilizarea cache-ului, trecerea de pe date mobile pe Wi-Fi și reluarea după verificare. Testele native Mornye și FFmpeg au folosit date de test.

APK-ul nu a fost instalat pe telefon în timpul verificării. Disponibilitatea unei piese reale și acceptarea sesiunii depind de serviciile externe. Pentru compilarea dintr-o copie nouă a proiectului, vezi [instrucțiunile de compilare](BUILDING.md), inclusiv pasul pentru Mornye.

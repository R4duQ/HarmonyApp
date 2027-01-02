# Harmony Online Mix pentru Android

YouTube Music furnizează recomandările, căutările și ordinea radioului. Harmony verifică mai întâi dacă piesa se află deja în biblioteca aplicației. Pentru **Python MP3**, aplicația cere apoi serverului asociat o înregistrare după artist, titlu, durată și calitatea aleasă.

Serverul folosește fișierele audio și video din dosarul ales. O recomandare care lipsește din ambele biblioteci este sărită în mix. Dacă o alegi manual, aplicația explică ce lipsește.

## Pornire din Harmony pe Android

1. Instalează APK-ul **Harmony Online Mix** pentru Android 10 sau mai nou, pe ARM64.
2. Deschide **Setări → Mixuri**, activează **Continuă online (experimental)** și alege **Mix din → Online**, apoi **Motor Online Mix → Python MP3**.
3. La **Dosar cu muzică pe telefon**, alege din memoria telefonului un dosar cu înregistrări audio sau video. Acordă aplicației acces de citire și selectează **256 kbps** sau **320 kbps**.
4. Pornește un mix. Harmony verifică biblioteca proprie, apoi caută în dosarul ales după artist, titlu, versiune și durată. Pentru fișiere fără etichete folosește un nume precum `Artist - Titlu.mp4`.

Motorul din APK pornește automat când trebuie să pregătească un fișier. Trimite un MP3 care are deja calitatea cerută direct în cache sau convertește fișierul local cu FFmpeg. Piesa următoare se pregătește în timpul celei curente. Prima conversie trebuie să se termine ca fișierul să poată fi redat. YouTube Music furnizează metadatele și recomandările prin internet.

## Server separat în Termux

1. Instalează APK-ul **Harmony Online Mix** pe un telefon ARM64 cu Android 10 sau mai nou. Instalează și Termux dintr-o sursă oficială. [Instalare Termux](https://github.com/termux/termux-app#installation)
2. Descarcă **Harmony-Online-Mix-Telefon.zip** în dosarul **Download** al telefonului. Pune fișierele audio sau video pe care vrei să le folosești în dosarul **Music** sau într-un dosar din spațiul partajat al telefonului.
3. La prima configurare, deschide Termux, instalează pachetele și acordă accesul la fișiere când Android îl cere.

   ```sh
   pkg update
   pkg install python ffmpeg openssl-tool unzip
   termux-setup-storage
   ```

4. Extrage serverul în dosarul privat al Termux și pornește-l. La pornirile următoare rulează doar comanda `python`.

   ```sh
   unzip "$HOME/storage/downloads/Harmony-Online-Mix-Telefon.zip" -d "$HOME/harmony-online-mix"
   python -B "$HOME/harmony-online-mix/server.py" "$HOME/storage/music"
   ```

   Pentru alt dosar, schimbă ultimul argument. De exemplu, folosește `"$HOME/storage/shared/Movies"` pentru dosarul **Movies**. Adresa implicită `127.0.0.1` ține conexiunea pentru audio pe telefon. Recomandările YouTube Music au nevoie de internet.
5. După indexare, copiază codul privat afișat. În Harmony, deschide **Setări → Mixuri**, activează **Continuă online (experimental)** și alege **Mix din → Online**, apoi **Motor Online Mix → Python MP3**. În **Server Python extern**, lipește codul și apasă **Verifică și salvează**. Alege **256 kbps** sau **320 kbps**. Legătura cu serverul extern este disponibilă când dosarul pentru motorul integrat nu este selectat.
6. Revino în Harmony și lasă sesiunea Termux deschisă în fundal. Dacă Android oprește sesiunea, pornește serverul din nou. Oprește-l cu Ctrl+C. La repornire, indexul va prelua fișierele noi.

În Termux, indexul, certificatul și cache-ul de conversii se află în `~/.harmony-online-mix`. Codul de asociere rămâne același la repornire când folosești același dosar și port.

## Pornire pe Windows

Pentru test, instalează APK-ul **Harmony Online Mix** pe un telefon ARM64 cu Android 10 sau mai nou. Are propriile setări și propriul cache, separat de Harmony. Dacă vrei să folosești și fișierele din telefon, acordă-i acces la muzică.

1. Conectează telefonul și calculatorul la aceeași rețea locală. Calculatorul poate fi conectat și prin cablu. Lasă internetul disponibil pentru recomandări.
2. Verifică în PowerShell că funcționează comenzile `python --version`, `ffmpeg -version`, `ffprobe -version` și `openssl version`. Ai nevoie de Python 3.11 sau mai nou, FFmpeg cu `libmp3lame`, FFprobe și OpenSSL cu opțiunea `-addext`. Serverul folosește biblioteca standard Python.
3. Dacă ai primit arhiva, extrage tot dosarul. Deschide **Porneste Online Mix.cmd**. Trage dosarul de muzică în fereastră, apasă Enter și alege adresa IPv4 a calculatorului din rețeaua telefonului. Comanda `ipconfig` arată adresa adaptorului Wi-Fi sau Ethernet.
4. Așteaptă indexarea. La prima pornire serverul citește metadatele cu FFprobe. La următoarele porniri refolosește indexul pentru fișierele neschimbate. Copiază integral codul privat, pe un singur rând, într-un mod în care doar tu îl poți vedea.
5. În aplicația Android deschide **Setări → Mixuri** și activează **Continuă online (experimental)**. Alege **Mix din → Online**, apoi **Motor Online Mix → Python MP3**. În **Server Python** lipește codul și apasă **Verifică și salvează**. Alege **256 kbps** sau **320 kbps**.
6. Lasă fereastra deschisă și calculatorul pornit. Pornește o piesă din Online sau pornește un mix de la o piesă din bibliotecă. Oprești serverul cu Ctrl+C. Pentru a adăuga piese noi, repornește serverul cu același dosar.

### Pornire din terminal

Din rădăcina proiectului, înlocuiește calea și adresa din exemplu cu cele ale calculatorului tău.

```powershell
python -B tools\online_mix\server.py "D:\Muzica" --host 192.168.1.25
```

Dacă terminalul este deschis în dosarul serverului extras din arhivă, folosește `python -B server.py --setup`. Poți alege alt port cu `--port 8766`. Fără `--host` sau `--setup`, accesul este limitat la calculator.

## Cum se pregătește următoarea piesă

- Serverul caută în subdosare și folosește câmpurile artist și titlu. Pentru fișiere fără etichete folosește nume ca `Artist - Titlu.flac`. Sunt acceptate și MP3, M4A, WAV, Opus, MP4, MKV și alte formate citite de FFmpeg. Păstrează în titlu versiunea, de exemplu Live sau Remix. Dacă ambele durate sunt cunoscute, diferența maximă admisă este de 4 secunde.
- Un MP3 la calitatea cerută se poate trimite direct. Dacă are o copertă foarte mare, serverul poate copia audio fără acea copertă. Pentru alte formate, FFmpeg extrage prima pistă audio și pregătește o copie MP3. Prima conversie trebuie să se termine înainte de transfer. Cererile următoare refolosesc copia.
- Pe telefon, redarea poate începe după circa 1,5 secunde de audio descărcat, în funcție de bufferul playerului. Următoarea piesă începe să se pregătească atunci când piesa curentă are aproximativ 8 secunde în avans sau s-a descărcat complet. Dacă playerul așteaptă date sau sari înainte în piesă, transferul secundar cedează prioritatea. La ieșirea audio către un calculator, aplicația așteaptă fișierul complet.
- O conexiune întreruptă se poate relua de unde a rămas dacă fișierul este același. Aplicația verifică formatul, durata, dimensiunea și amprenta SHA-256 înainte de publicarea în cache. O rețea lentă, un salt imediat la altă piesă sau o primă conversie lungă pot produce în continuare o pauză.
- Cache-ul Harmony are limita de 1 GiB. Cache-ul de conversii al serverului are limita de 2 GiB. Fișierele originale rămân intacte. Limita pe înregistrare este de 64 MiB pentru copia MP3 și 1.600 de secunde pentru sursă. Regulile de selecție ale radioului pot fi mai restrictive.

## Conectare și confidențialitate

Conexiunea folosește HTTPS. Codul include adresa, amprenta certificatului și cheia de acces. Păstrează-l privat. Pe telefon, **Elimină asocierea** șterge codul salvat. Pe calculator, indexul, certificatul, cheia, codul și conversiile sunt în `%USERPROFILE%\.harmony-online-mix\<id-dosar>`. Poți alege alt loc privat cu `--state-dir`. Folosește câte un director de stare pentru fiecare bibliotecă.

- Dacă serverul nu răspunde pe telefon, verifică dacă Termux încă rulează comanda. Pentru serverul de pe Windows, verifică adresa, portul și rețeaua. Dacă Windows cere acces, permite-l numai pe rețeaua privată de încredere. O rețea de oaspeți poate izola dispozitivele.
- Dacă s-a schimbat adresa, certificatul sau dosarul, asociază telefonul folosind noul cod. Dacă ai divulgat codul, oprește serverul, redenumește fișierul `access-token` din directorul de stare și repornește serverul. Codul vechi nu mai poate deschide conexiuni noi.
- Dacă vezi piesa în recomandări, dar nu o poți reda, verifică dacă există în dosar exact acea versiune, cu artistul și titlul potrivite. Repornește serverul după ce schimbi fișierele. Aplicația nu contactează un convertor public.

## Verificare pentru dezvoltatori

Din rădăcina proiectului, cu instrumentele de mai sus în PATH și mediul Android configurat, rulează

```powershell
python -B tools\online_mix\test_server.py -v
.\gradlew.bat :feature:downloads:testDebugUnitTest --tests "*PythonMix*" --tests "*Online*" :feature:settings:testDebugUnitTest --tests "*PythonMix*" :playback:service:testDebugUnitTest --tests "*OnlineStreamDataSourceTest"
```

Testul Android de integrare pornește serverul pe interfața locală, folosește audio sintetic și simulează o întrerupere. Verifică în raport că testul a rulat. Dacă mediul nu găsește Python, poți seta variabila `HARMONY_MIX_PYTHON` la executabilul Python 3.11 sau mai nou.

Pentru o instalare separată de aplicația principală, cu mediul nativ al proiectului configurat, folosește `.\gradlew.bat -PharmonyAbi=arm64-v8a -PharmonyOnlineMixTest=true :app:assembleDebug`. Compilarea obișnuită a aplicației conține aceeași funcție Online Mix.

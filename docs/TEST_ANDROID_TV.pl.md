# Próba aplikacji na Androidzie i Android TV

Cztery części. Rób tylko te, do których masz sprzęt:
**A** prawdziwy telefon (ok. 40 min), **B** emulator telefonu (10 min), **C** emulator Android TV (30 min),
**D** prawdziwy telewizor z pilotem, jeśli go masz (30 min). Część **E** to jedna noc bez wylogowania.

**Jak wypełniać.** W kolumnie „Wynik” wpisz jedno z trzech: **zaliczone**, **nie zaliczone** albo **pominięte**. Gdy coś
jest nie tak, dopisz w „Uwagi” numer kroku i jedno zdanie, co się stało. Na końcu jest krótki wzór do wklejenia na czat.
Zdjęcie ekranu bardzo pomaga. Błąd można też wysłać z aplikacji: Ustawienia → Zgłoś problem.

## Przygotowanie

1. **Aplikacja próbna.** Na GitHubie w repozytorium LisekMovie-Android otwórz *Actions* → *CI* → najnowszy zielony
   przebieg gałęzi `faza-49-k` → na dole *Artifacts* → `LisekMovie-android-test`. Trzeba być zalogowanym na GitHubie.
   W pobranym zipie jest plik `.apk`; otwórz go na telefonie i pozwól na instalację z tego źródła.
   Na komputerze to samo robi `./gradlew installDebug` (gałąź `faza-49-k`).
2. Aplikacja próbna nazywa się **LisekMovie (test)** i instaluje się **obok** zwykłej: niczego nie trzeba odinstalowywać,
   a zalogowanie i pobrane pliki w zwykłej aplikacji zostają. Kolejną próbną wersję z GitHuba instaluje się po
   odinstalowaniu poprzedniej próbnej.
3. Emulatory: `start-tv-emulator.ps1` (telewizor) i `start-tv-emulator.ps1 -Phone` (telefon), potem przeciągnij `.apk` na
   okno emulatora.
4. Telefon i serwer w tej samej sieci Wi-Fi. Na serwerze: jeden film, serial z co najmniej dwoma odcinkami, drugie
   konto do wspólnego oglądania i konto administratora do części z panelem.

## A. Prawdziwy telefon

### A1. Serwer i logowanie
| Krok | Zrób | Powinno się stać | Wynik | Uwagi |
|---|---|---|---|---|
| A1.1 | Otwórz aplikację pierwszy raz i dodaj serwer. | W części „Znalezione w Twojej sieci” sam pojawia się Twój serwer (do 10 sekund). | | |
| A1.2 | Wybierz znaleziony serwer. | Aplikacja zapisuje go i przechodzi do logowania. Adresu nie trzeba wpisywać. | | |
| A1.3 | Dodaj ten sam serwer drugi raz, wpisując adres, np. `192.168.1.20`. | Działa także bez portu. | | |
| A1.4 | Wybierz logowanie kodem. Na komputerze, gdzie jesteś zalogowany, otwórz podany adres i wpisz kod. | Telefon sam się loguje po zatwierdzeniu. | | |
| A1.5 | Wyloguj się. Zaloguj się jeszcze raz, skanując kod QR drugim telefonem. | Strona otwiera się z wpisanym kodem; po zatwierdzeniu aplikacja jest zalogowana. | | |
| A1.6 | Wyloguj się i zaloguj hasłem. | Działa jak dotąd. | | |
| A1.7 | Wyłącz w Ustawieniach „Szukaj serwerów w sieci lokalnej” i wróć do dodawania serwera. | Lista znalezionych znika, adres nadal da się wpisać. | | |

### A2. Odtwarzanie
| Krok | Zrób | Powinno się stać | Wynik | Uwagi |
|---|---|---|---|---|
| A2.1 | Włącz film, przewiń palcem po pasku. | Obraz i dźwięk są, nad paskiem widać miniatury. | | |
| A2.2 | Zamknij film w połowie i otwórz go ponownie. | Wznawia się w tym samym miejscu. | | |
| A2.3 | Obejrzyj końcówkę odcinka serialu. | Następny odcinek włącza się sam. | | |
| A2.4 | W trakcie filmu wyłącz Wi-Fi na 10 sekund i włącz. | Film wraca sam, bez wychodzenia z odtwarzacza. | | |
| A2.5 | Wróć na stronę główną. | Film jest w „Oglądaj dalej”, z paskiem postępu. | | |
| A2.6 | Jeśli serwer ma telewizję na żywo: włącz kanał, zmień na następny. | Oba kanały grają. | | |

### A3. Polecenia z panelu administratora
W przeglądarce na innym urządzeniu zaloguj się na konto administratora: **Panel administratora → Panel główny → Teraz
online**. Na liście powinno być widać testowane urządzenie. Aplikacja na telefonie musi być na ekranie.

| Krok | Zrób | Powinno się stać | Wynik | Uwagi |
|---|---|---|---|---|
| A3.1 | Włącz film na urządzeniu. W panelu naciśnij **Pauza**. | Film staje w ciągu 1–2 sekund, panel pisze „Wykonano”. | | |
| A3.2 | **Wznów** | Film gra dalej od tego samego miejsca. | | |
| A3.3 | **+30 s**, potem **-30 s** | Film przeskakuje do przodu, potem wraca. | | |
| A3.4 | **Wiadomość**: tytuł, treść, czas 10 s, wyślij | Wiadomość pojawia się na filmie i znika sama po 10 sekundach. | | |
| A3.5 | **Wiadomość** z rodzajem „Ostrzeżenie”, „Do zamknięcia przez użytkownika” i „Wstrzymaj wideo na czas wiadomości” | Film staje, wiadomość czeka na OK. Po OK film gra dalej. | | |
| A3.6 | **Zatrzymaj** | Odtwarzacz się zamyka. Ponowne włączenie filmu proponuje to samo miejsce. | | |
| A3.7 | Otwórz dowolny film (samą stronę) i naciśnij **Do menu głównego** | Aplikacja wraca na stronę główną. | | |
| A3.8 | **Odśwież aplikację** | Strona wczytuje się od nowa, bez wylogowania. | | |
| A3.9 | Gdy nic nie gra, naciśnij **Pauza** (jeśli panel pozwala) | Nic złego się nie dzieje; panel mówi, że nic nie gra. | | |

### A4. Wspólne oglądanie
Potrzebne jest drugie urządzenie z drugim kontem: komputer, iPhone albo przeglądarka.

| Krok | Zrób | Powinno się stać | Wynik | Uwagi |
|---|---|---|---|---|
| A4.1 | Na stronie filmu naciśnij „Oglądaj z innymi”. | Widać kod pokoju i link do wysłania. | | |
| A4.2 | Na drugim urządzeniu wybierz „Dołącz do pokoju” i wpisz kod. | Drugie urządzenie otwiera ten sam film. | | |
| A4.3 | Naciśnij „Zacznij oglądać” na telefonie. | Oba urządzenia grają w tym samym momencie (różnica do ok. 1 sekundy). | | |
| A4.4 | Pauza na telefonie, wznowienie na drugim urządzeniu. | Oba stają i ruszają razem; widać, kto to zrobił. | | |
| A4.5 | Przewiń na drugim urządzeniu o kilka minut. | Telefon przeskakuje w to samo miejsce. | | |
| A4.6 | Wyjdź z pokoju na telefonie. | Drugie urządzenie ogląda dalej bez przeszkód. | | |

## B. Emulator telefonu

Emulator nie widzi serwerów w sieci (działa za własną siecią), więc adres trzeba wpisać ręcznie. To nie jest błąd.

| Krok | Zrób | Powinno się stać | Wynik | Uwagi |
|---|---|---|---|---|
| B1 | Dodaj serwer, wpisując adres, i zaloguj się. | Działa. | | |
| B2 | Włącz film na 2 minuty. | Gra. Trzaski dźwięku na samym emulatorze są normalne. | | |
| B3 | Obróć ekran na stronie głównej, na stronie filmu i w filmie. | Nic nie znika i nic się nie nakłada; film gra dalej. | | |
| B4 | W ustawieniach Androida ustaw największy tekst i przejrzyj aplikację. | Napisy mieszczą się na przyciskach. | | |
| B5 | Przełącz język aplikacji na angielski i z powrotem. | Wszystkie teksty się zmieniają. | | |

## C. Emulator Android TV

Klawisze: strzałki, Enter = OK, Esc = Wstecz. Nie używaj myszki, bo telewizor jej nie ma.

| Krok | Zrób | Powinno się stać | Wynik | Uwagi |
|---|---|---|---|---|
| C1 | Dodaj serwer, wpisując adres, i zaloguj się kodem. | Całość da się zrobić samymi strzałkami i OK. | | |
| C2 | Przejdź strzałkami całą stronę główną, bibliotekę, stronę filmu i ustawienia. | Zawsze widać, co jest zaznaczone. Nigdzie nie da się utknąć. | | |
| C3 | Włącz film; użyj OK (pauza), strzałek (przewijanie) i Wstecz. | Działa, widać miniatury przy przewijaniu. | | |
| C4 | Obejrzyj kawałek filmu, wróć na ekran główny **telewizora** (Home). | W wierszu „Oglądaj dalej” systemu jest ten film **z plakatem** (nie szara plansza). | | |
| C5 | Wybierz film z tego wiersza. | Aplikacja otwiera go we właściwym miejscu. | | |
| C6 | Uruchom ponownie emulator i znów zajrzyj na ekran główny. | Plakaty nadal są. | | |

Polecenia z panelu na Android TV:

W przeglądarce na innym urządzeniu zaloguj się na konto administratora: **Panel administratora → Panel główny → Teraz
online**. Na liście powinno być widać testowane urządzenie. 

| Krok | Zrób | Powinno się stać | Wynik | Uwagi |
|---|---|---|---|---|
| CP.1 | Włącz film na urządzeniu. W panelu naciśnij **Pauza**. | Film staje w ciągu 1–2 sekund, panel pisze „Wykonano”. | | |
| CP.2 | **Wznów** | Film gra dalej od tego samego miejsca. | | |
| CP.3 | **+30 s**, potem **-30 s** | Film przeskakuje do przodu, potem wraca. | | |
| CP.4 | **Wiadomość**: tytuł, treść, czas 10 s, wyślij | Wiadomość pojawia się na filmie i znika sama po 10 sekundach. | | |
| CP.5 | **Wiadomość** z rodzajem „Ostrzeżenie”, „Do zamknięcia przez użytkownika” i „Wstrzymaj wideo na czas wiadomości” | Film staje, wiadomość czeka na OK. Po OK film gra dalej. OK działa z klawiatury (Enter). | | |
| CP.6 | **Zatrzymaj** | Odtwarzacz się zamyka. Ponowne włączenie filmu proponuje to samo miejsce. | | |
| CP.7 | Otwórz dowolny film (samą stronę) i naciśnij **Do menu głównego** | Aplikacja wraca na stronę główną. | | |
| CP.8 | **Odśwież aplikację** | Strona wczytuje się od nowa, bez wylogowania. | | |
| CP.9 | Gdy nic nie gra, naciśnij **Pauza** (jeśli panel pozwala) | Nic złego się nie dzieje; panel mówi, że nic nie gra. | | |

Wspólne oglądanie na Android TV:

| Krok | Zrób | Powinno się stać | Wynik | Uwagi |
|---|---|---|---|---|
| CW.1 | Otwórz pokój na telefonie i dołącz kodem na telewizorze („Dołącz do pokoju”). | Kod da się wpisać strzałkami; film otwiera się na telewizorze. | | |
| CW.2 | Pauza i przewijanie z obu stron. | Oba urządzenia zachowują się tak samo. | | |

## D. Prawdziwy telewizor z Android TV i pilotem (jeśli masz)

Emulator nie pokaże szukania serwera, pilota ani prawdziwego obrazu 4K i HDR.

| Krok | Zrób | Powinno się stać | Wynik | Uwagi |
|---|---|---|---|---|
| D1 | Dodaj serwer. | Serwer sam pojawia się w „Znalezione w Twojej sieci”. | | |
| D2 | Zaloguj się, skanując kod QR telefonem. | Telewizor sam się loguje. | | |
| D3 | Obsłuż aplikację samym pilotem, także przyciskami odtwarzania i Wstecz. | Wszystko działa, zaznaczenie zawsze widać. | | |
| D4 | Włącz film 4K lub HDR, jeśli jest na serwerze. | Gra płynnie; kolory nie są szare ani przepalone. | | |
| D5 | Z panelu wyślij Pauza, Wznów, +30 s, Wiadomość, Zatrzymaj, Do menu głównego. | Każde działa; wiadomość zamyka przycisk OK na pilocie. | | |
| D6 | Obejrzyj kawałek i naciśnij Home. | „Oglądaj dalej” na ekranie głównym ma plakaty. | | |
| D7 | Uśpij telewizor w trakcie filmu i włącz po 5 minutach. | Aplikacja działa dalej, film da się wznowić. | | |

## E. Cała noc bez wylogowania

| Krok | Zrób | Powinno się stać | Wynik | Uwagi |
|---|---|---|---|---|
| E1 | Zostaw aplikację włączoną i zalogowaną na ponad godzinę, potem włącz film. | Nie prosi o logowanie. | | |
| E2 | Zostaw urządzenie na noc. Rano otwórz aplikację. | Nadal jest zalogowana, strona główna się wczytuje. | | |
| E3 | Rano wyślij z panelu wiadomość. | Dociera. | | |

## Wzór wyników do wklejenia na czat

Skopiuj, uzupełnij i wklej. Wystarczy wpisać „zaliczone” przy całej części, a szczegóły tylko przy tym, co nie wyszło.

```
PRÓBA: Android / Android TV
Data:
Urządzenie i wersja systemu:
Wersja aplikacji (numer przebiegu CI albo commit):
Serwer (wersja):

Część                             | Wynik (zaliczone / nie zaliczone / pominięte)
----------------------------------|----------------------------------------------
A1 serwer i logowanie             | 
A2 odtwarzanie                    | 
A3 polecenia z panelu             | 
A4 wspólne oglądanie              | 
B emulator telefonu               | 
C emulator Android TV             | 
C polecenia z panelu              | 
C wspólne oglądanie               | 
D prawdziwy telewizor             | 
E noc bez wylogowania             | 

Co nie wyszło (krok, co zrobiłem, co się stało, czy powtarza się za każdym razem):
1.
2.

Inne uwagi (wygląd, szybkość, niejasne teksty):
```

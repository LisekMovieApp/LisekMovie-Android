# Wyniki prób Androida i Android TV (2026-12-22)

Lista prób: `docs/TEST_ANDROID_TV.pl.md`. Próby robił Claude na laptopie Przemka, na emulatorach telefonu i telewizora
(API 36), wersja próbna z gałęzi `faza-49-k`, commity e36db0b, f44a6d0 i 5fdef2f. **To nie są prawdziwe urządzenia.**

## Pierwsza próba, na serwerze kolegi

| Kroki | Wynik |
|---|---|
| A1.3, A1.4, A1.7, A2.1, A2.2, A2.4, A2.5 | działa |
| B1, B2, B3, B5 | działa |
| C1, C4, C5, C6 | działa |
| B4, C2, C3 | działa częściowo, błędy niżej |
| A2.3 | pominięte |

Filmy w jakości 720p ruszały od początku i od środka. Szybkie zmiany ścieżek i zamknięcie w ciągu sekundy nie gubiły
miejsca.

## Znalezione błędy

Poprawki są w commitach e6fffa3 i f44a6d0. Druga próba potwierdziła je na emulatorach, z wyjątkami opisanymi niżej.

| | Błąd | Stan |
|---|---|---|
| 1 | TV: pełne statystyki zasłaniały napisy, a przy widocznym pasku były ucięte i pilotem nie dało się ich przewinąć | poprawione: szerokie, niskie okno w trzech kolumnach |
| 2 | TV: Wstecz przy otwartych statystykach zamykał film | poprawione |
| 3 | Zmiana dźwięku albo jakości dodawała fałszywe „1 zacięcie” | poprawione |
| 4 | Statystyki: brak bitrate przy odtwarzaniu bezpośrednim, „H264” obok „H.264”, linia bufora przy górnej krawędzi, niejasny „Remux”, wyłączanie się przy następnym filmie | poprawione; bitrate jest średnią z rozmiaru pliku, razem z dźwiękiem |
| 5 | Telefon: okno statystyk zasłaniało przyciski | poprawione: przy widocznych przyciskach jest tylko linia skrótu |
| 6 | TV: po powrocie ze strony filmu zaznaczenie skakało na „Strona główna” | poprawione na stronie głównej, w bibliotekach, wyszukiwaniu, na stronie filmu, osoby i kolekcji |
| 7 | TV: ramka pierwszej karty w „Filmy” ucięta po bokach; po obejrzeniu filmu karta w „Oglądaj dalej” ucięta z lewej | poprawione |
| 8 | TV: Wstecz na dole strony głównej od razu zamykał aplikację | poprawione: najpierw wraca na górę |
| 9 | „Serwer nie odpowiada”: żaden przycisk nie był zaznaczony | poprawione |
| 10 | Napisy nachodziły na pasek odtwarzacza | poprawione |
| 11 | Podwójne nazwy, np. „Polski – pol - polski” | poprawione |
| 12 | Największy tekst w telefonie: ucięte „Więcej informacji”, łamane „Reżyseria” i „Scenariusz”, ucięte opisy ścieżek | poprawione |
| 13 | Dwa kółka ładowania naraz po zerwaniu sieci; „0.3 Mb/s” z kropką | poprawione |

## Druga i trzecia próba, na udawanym serwerze

Serwer kolegi przenosił się na nową maszynę, więc obie próby szły na przerobionej kopii `tools/mock_server.py` z
repozytorium Desktopu. Aplikacja ani razu się nie wysypała. Przejście do następnego odcinka na telewizorze działa.

Druga próba (f44a6d0) znalazła jeszcze poniższe błędy. Poprawki są w 6a1628d i 5fdef2f, a trzecia próba (5fdef2f)
potwierdziła wszystkie:

| | Błąd | Stan |
|---|---|---|
| 14 | Zmiana dźwięku albo jakości nadal dodawała „1 zacięcie” | poprawione i sprawdzone: 0 po dwóch seriach po 5 zmian |
| 15 | Zwykłe napisy VTT zostawały pod paskiem odtwarzacza | poprawione i sprawdzone |
| 16 | TV: na stronie osoby Wstecz zaznaczał pierwszy film zamiast otwartego serialu | poprawione i sprawdzone, także w kolekcji i wyszukiwaniu |
| 17 | TV: Wstecz z pierwszego rzędu strony głównej zamykał aplikację | poprawione i sprawdzone |
| 18 | Telefon: statystyki zasłaniały napisy, a wykres był dopiero po przewinięciu | poprawione i sprawdzone |
| 19 | Telefon z największym tekstem: ucięte napisy w ustawieniach odtwarzacza | poprawione i sprawdzone |
| 20 | „1.25×” z kropką, „EAC3” obok „E-AC-3” | poprawione i sprawdzone |
| 21 | TV: z pola hasła nie dało się przejść strzałką na „Zaloguj się” | poprawione i sprawdzone |
| 22 | TV: kanał aplikacji nie powstawał na ekranie głównym telewizora | poprawione i sprawdzone |

Uwagi z trzeciej próby są poprawione w następnym commicie, ale **jeszcze niesprawdzone na emulatorze**:

| | Uwaga | Poprawka |
|---|---|---|
| 23 | Telefon z największym tekstem: statystyki nie mieszczą się i zasłaniają napisy | w tym oknie tekst rośnie tylko trochę |
| 24 | Telefon z największym tekstem: „10” wychodzi poza strzałkę przewijania | liczba nie rośnie |
| 25 | TV, dwa razy: po powrocie do aplikacji strona błędu, choć serwer działał | prawdopodobna przyczyna: pokazywał się stary błąd z czasu, gdy aplikacja była w tle; teraz widać ładowanie. Przyczyna niepotwierdzona |
| 26 | Nazwa kanału na telewizorze powtarzała „LisekMovie” | skrócona do „Top 10” |

## Czego nie sprawdzono
- Przejścia do następnego odcinka na telefonie.
- Prawdziwej konwersji na serwerze, plików z napisami ASS i pliku MP4 ze spisem treści na końcu (z udawanego serwera kilka
  razy nie ruszył; nie wiadomo, czy to wina aplikacji).
- Dźwięku E-AC-3 w niższej jakości (P1-8): emulator go nie obsługuje, więc serwer go przerabiał i błąd się nie pokazał.
  Na prawdziwym urządzeniu nadal może wystąpić.
- Poleceń z panelu, wspólnego oglądania, mDNS.
- Żadnego prawdziwego telefonu ani telewizora.


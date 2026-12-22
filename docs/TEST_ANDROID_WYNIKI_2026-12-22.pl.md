# Wyniki prób Androida i Android TV (2026-12-22)

Lista prób: `docs/TEST_ANDROID_TV.pl.md`. Próby robił Claude na laptopie Przemka, na emulatorach telefonu i telewizora
(API 36), wersja próbna z gałęzi `faza-49-k`, commit e36db0b. **To nie są prawdziwe urządzenia.**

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

Poprawki są w commitach e6fffa3 i f44a6d0, CI zielone. „Poprawione” znaczy: w kodzie. Na emulatorze sprawdza to
dopiero druga próba.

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

## Czego nie sprawdzono
- Przejścia do następnego odcinka, odtwarzacza z największym tekstem i w pionie.
- Dźwięku E-AC-3 w niższej jakości (P1-8): emulator go nie obsługuje, więc serwer go przerabiał i błąd się nie pokazał.
  Na prawdziwym urządzeniu nadal może wystąpić.
- Poleceń z panelu, wspólnego oglądania, mDNS.
- Żadnego prawdziwego telefonu ani telewizora.

## Druga próba
W toku, commit f44a6d0. Serwer kolegi przenosi się na nową maszynę, więc na udawanym serwerze
(`tools/mock_server.py` z repozytorium Desktopu).

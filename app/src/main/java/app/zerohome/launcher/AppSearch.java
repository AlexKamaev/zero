package app.zerohome.launcher;

import java.util.List;
import java.util.Locale;

final class AppSearch {
    enum Match { DIRECT, OTHER_LAYOUT, NONE }

    private static final String ENGLISH_LAYOUT = "`qwertyuiop[]asdfghjkl;'zxcvbnm,.";
    private static final String RUSSIAN_LAYOUT = "ёйцукенгшщзхъфывапролджэячсмитьбю";

    private final String query;
    private final String asEnglish;
    private final String asRussian;

    AppSearch(String input) {
        String typed = input.trim().toLowerCase(Locale.ROOT);
        query = normalize(typed);
        asEnglish = normalize(changeLayout(typed, RUSSIAN_LAYOUT, ENGLISH_LAYOUT));
        asRussian = normalize(changeLayout(typed, ENGLISH_LAYOUT, RUSSIAN_LAYOUT));
    }

    Match match(String packageName, String systemLabel, String shortcutName) {
        if (query.isEmpty()) {
            return Match.DIRECT;
        }
        String label = normalize(systemLabel);
        String name = normalize(shortcutName);
        List<String> aliases = aliases(packageName);
        if (matches(query, label, name, aliases)) {
            return Match.DIRECT;
        }
        if (matchesOtherLayout(asEnglish, label, name, aliases)
                || matchesOtherLayout(asRussian, label, name, aliases)) {
            return Match.OTHER_LAYOUT;
        }
        return Match.NONE;
    }

    private boolean matchesOtherLayout(String corrected, String label, String name, List<String> aliases) {
        return !corrected.equals(query) && matches(corrected, label, name, aliases);
    }

    private static boolean matches(String query, String label, String name, List<String> aliases) {
        if (name.contains(query) || label.contains(query)) {
            return true;
        }
        return query.length() >= 2 && aliases.stream().anyMatch(alias -> alias.contains(query));
    }

    private static String changeLayout(String input, String from, String to) {
        StringBuilder corrected = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char character = input.charAt(i);
            int key = from.indexOf(character);
            corrected.append(key < 0 ? character : to.charAt(key));
        }
        return corrected.toString();
    }

    private static String normalize(String text) {
        return text.toLowerCase(Locale.ROOT).replace('ё', 'е');
    }

    private static List<String> aliases(String packageName) {
        return switch (packageName) {
            case "com.android.chrome" -> List.of("хром", "гугл хром");
            case "com.google.android.youtube" -> List.of("ютуб", "ютьюб");
            case "com.google.android.apps.youtube.music" -> List.of("ютуб музыка", "ютьюб музыка");
            case "com.instagram.android" -> List.of("инстаграм", "инста");
            case "org.telegram.messenger", "org.telegram.messenger.web" -> List.of("телеграм", "телега", "тг");
            case "com.whatsapp" -> List.of("ватсап", "вотсап", "вацап", "уотсап");
            case "com.google.android.gm" -> List.of("джимейл", "гмейл", "гугл почта");
            case "com.viber.voip" -> List.of("вайбер", "вибер");
            case "com.imo.android.imoim" -> List.of("имо");
            case "com.google.android.apps.maps" -> List.of("гугл карты");
            case "com.google.android.apps.docs" -> List.of("гугл диск");
            case "com.google.android.calendar", "com.samsung.android.calendar" -> List.of("календарь");
            case "com.google.android.apps.authenticator2" -> List.of("гугл аутентификатор");
            case "com.azure.authenticator" -> List.of("майкрософт аутентификатор");
            case "com.idamob.tinkoff.android" -> List.of("т банк", "тинькофф");
            case "am.araratbank.araratbankmobile" -> List.of("араратбанк", "арарат банк");
            case "ru.ozon.app.android" -> List.of("озон");
            case "com.wildberries.ru" -> List.of("вайлдберриз", "вб");
            case "com.spotify.music" -> List.of("спотифай");
            default -> List.of();
        };
    }
}

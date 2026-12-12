package ru.logunov.bydsplit;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Closed, whole-utterance grammar. Unknown suffixes and negations never become writes. */
final class VoiceCommands {
    enum Action { COMFORT, CLIMATE, SEATS, BATTERY, TRIPS, SETTINGS, CAR, MUSIC, MESSAGES, CAMERA, SOC, FUEL, VOLTAGE, TYRES, WIPERS, WIPER_RAISE, WIPER_PARK, BODY, CONFIRM, CANCEL }
    static final class Command {
        final Action action;
        final ComfortState.Field field;
        final int value;
        final SongBodyControl.Target body;
        Command(Action action) { this(action, null, 0); }
        Command(Action action, ComfortState.Field field, int value) {
            this(action, field, value, null);
        }
        private Command(Action action, ComfortState.Field field, int value, SongBodyControl.Target body) {
            this.action = action;
            this.field = field;
            this.value = value;
            this.body = body;
        }
    }
    private static final Pattern BODY_COMMAND = Pattern.compile("(открой|закрой|опусти|подними) (.+)");

    private static Command bodyCommand(String phrase) {
        Matcher match = BODY_COMMAND.matcher(phrase);
        if (!match.matches()) return null;
        String verb = match.group(1);
        SongBodyControl.Target target;
        switch (match.group(2)) {
            case "шторку": case "шторку люка": case "шторку крыши": target = SongBodyControl.Target.SHADE; break;
            case "люк": case "панорамный люк": target = SongBodyControl.Target.ROOF; break;
            case "багажник": case "задний багажник": case "дверь багажника": target = SongBodyControl.Target.TAILGATE; break;
            case "окна": case "все окна": case "все стекла": target = SongBodyControl.Target.WINDOWS; break;
            case "передние окна": case "передние стекла": target = SongBodyControl.Target.FRONT; break;
            case "задние окна": case "задние стекла": target = SongBodyControl.Target.REAR; break;
            case "окно водителя": case "водительское окно": case "переднее левое окно": target = SongBodyControl.Target.DRIVER; break;
            case "окно пассажира": case "переднее правое окно": case "переднее пассажирское окно": target = SongBodyControl.Target.PASSENGER; break;
            case "заднее левое окно": case "левое заднее окно": target = SongBodyControl.Target.REAR_LEFT; break;
            case "заднее правое окно": case "правое заднее окно": target = SongBodyControl.Target.REAR_RIGHT; break;
            default: return null;
        }
        if ((verb.equals("опусти") || verb.equals("подними")) && (target == SongBodyControl.Target.SHADE
                || target == SongBodyControl.Target.ROOF || target == SongBodyControl.Target.TAILGATE)) return null;
        return new Command(Action.BODY, null, verb.equals("открой") || verb.equals("опусти") ? 1 : 0, target);
    }

    static String normalize(String text) {
        return text.toLowerCase(Locale.ROOT).replace('ё','е').replaceAll("[.,!?]", " ")
                .replaceAll("(?<![\\p{L}\\p{N}_])пожалуйста(?![\\p{L}\\p{N}_])", " ").trim().replaceAll("\\s+", " ");
    }
    static Command parse(String text) {
        if (text == null) return null;
        String s=normalize(text);
        String[] words={"один","два","три","четыре","пять","шесть","семь"};
        for(int i=0;i<words.length;i++)s=s.replaceAll("(?<![\\p{L}\\p{N}_])"+words[i]+"(?![\\p{L}\\p{N}_])",String.valueOf(i+1));
        s=s.replace("двадцать 1","21").replace("двадцать 2","22").replace("двадцать 3","23")
                .replace("двадцать 4","24").replace("двадцать 5","25").replace("двадцать 6","26").replace("двадцать 7","27")
                .replace("двадцать восемь","28").replace("двадцать девять","29")
                .replace("тридцать 1","31").replace("тридцать 2","32").replace("тридцать 3","33")
                .replace("семнадцать","17").replace("восемнадцать","18").replace("девятнадцать","19").replace("двадцать","20").replace("тридцать","30");
        switch(s) {
            case "отмена": case "отмени": case "стоп": case "не подтверждаю": return new Command(Action.CANCEL);
            case "подтверждаю": case "да подтверждаю": return new Command(Action.CONFIRM);
            case "открой климат": case "покажи климат": return new Command(Action.CLIMATE);
            case "открой сиденья": return new Command(Action.SEATS);
            case "открой батарею": case "покажи батарею": return new Command(Action.BATTERY);
            case "покажи поездки": case "открой поездки": return new Command(Action.TRIPS);
            case "открой настройки": return new Command(Action.SETTINGS);
            case "покажи машину": case "главный экран": return new Command(Action.CAR);
            case "открой музыку": return new Command(Action.MUSIC);
            case "открой макс": case "открой сообщения": return new Command(Action.MESSAGES);
            case "открой камеры": return new Command(Action.CAMERA);
            case "покажи датчики колес": case "открой датчики колес": return new Command(Action.TYRES);
            case "открой сервисное положение дворников": return new Command(Action.WIPERS);
            case "дворники в сервисное положение": case "поставь дворники в сервисное положение": case "подними дворники для обслуживания": case "включи сервисное положение дворников": return new Command(Action.WIPER_RAISE);
            case "дворники на место": case "верни дворники на место": case "верни дворники в обычное положение": case "выключи сервисное положение дворников": return new Command(Action.WIPER_PARK);
            case "сколько заряда": case "какой заряд батареи": return new Command(Action.SOC);
            case "сколько бензина": case "какой уровень топлива": return new Command(Action.FUEL);
            case "какое напряжение аккумулятора": return new Command(Action.VOLTAGE);
            default: break;
        }
        Command body = bodyCommand(s);
        if (body != null) return body;
        if(s.equals("включи подогрев")||s.equals("включи подогрев сиденья"))return new Command(Action.COMFORT,ComfortState.Field.DRIVER_HEAT,1);
        if(s.equals("выключи подогрев")||s.equals("выключи подогрев сиденья"))return new Command(Action.COMFORT,ComfortState.Field.DRIVER_HEAT,0);
        Matcher m=Pattern.compile("(включи|выключи) (климат|кондиционер|автоклимат|рециркуляцию|обогрев лобового стекла|обогрев заднего стекла|подогрев руля)").matcher(s);
        if(m.matches()) {
            ComfortState.Field f;
            switch(m.group(2)) {
                case "климат": f=ComfortState.Field.POWER; break;
                case "кондиционер": f=ComfortState.Field.COMPRESSOR; break;
                case "автоклимат": f=ComfortState.Field.AUTO; break;
                case "рециркуляцию": f=ComfortState.Field.CYCLE; break;
                case "обогрев лобового стекла": f=ComfortState.Field.FRONT; break;
                case "обогрев заднего стекла": f=ComfortState.Field.REAR; break;
                default: f=ComfortState.Field.WHEEL;
            }
            return new Command(Action.COMFORT,f,m.group(1).equals("включи")?1:0);
        }
        m=Pattern.compile("(?:поставь|установи) (?:температуру|климат) (?:на )?(\\d{2})(?: градус(?:а|ов)?)?").matcher(s);
        if(m.matches()) {
            int n=Integer.parseInt(m.group(1));
            return n>=17&&n<=33?new Command(Action.COMFORT,ComfortState.Field.DRIVER_TEMP,n):null;
        }
        m=Pattern.compile("(включи|выключи) (подогрев|вентиляцию) (?:сиденья )?(водителя|пассажира)(?: на ([12])(?: уровень)?)?").matcher(s);
        if(m.matches()) {
            boolean heat=m.group(2).equals("подогрев"), driver=m.group(3).equals("водителя");
            ComfortState.Field f=heat?(driver?ComfortState.Field.DRIVER_HEAT:ComfortState.Field.PASSENGER_HEAT)
                    :(driver?ComfortState.Field.DRIVER_VENT:ComfortState.Field.PASSENGER_VENT);
            if(m.group(1).equals("выключи")&&m.group(4)!=null)return null;
            return new Command(Action.COMFORT,f,m.group(1).equals("выключи")?0:m.group(4)==null?1:Integer.parseInt(m.group(4)));
        }
        m=Pattern.compile("(?:поставь|установи) вентилятор на ([1-7])").matcher(s);
        return m.matches()?new Command(Action.COMFORT,ComfortState.Field.FAN,Integer.parseInt(m.group(1))):null;
    }
}

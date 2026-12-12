package ru.logunov.bydsplit;
public final class SongWakeWordTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args){
        check(SongWakeWord.command("Сон, дворники в сервисное положение").equals("дворники в сервисное положение"));
        check(SongWakeWord.command("Song включи подогрев").equals("включи подогрев"));
        check(SongWakeWord.command("Сонг, верни дворники на место!").equals("верни дворники на место"));
        for(String text:new String[]{"включи подогрев","мне приснился сон включи подогрев","сонный включи подогрев","соната дворники в сервисное положение","не сон включи подогрев"})check(SongWakeWord.command(text)==null);
        check(SongWakeWord.command("Сон").isEmpty());
        check(SongWakeWord.command("Сунь").isEmpty());
        check(SongWakeWord.command("Сонь — закрой люк").equals("закрой люк"));
        check(SongWakeWord.command("Су́н, закрой окна").equals("закрой окна"));
        check(SongWakeWord.command("сундук открыт") == null);
        check(SongWakeWord.command("сонный кот") == null);
        check(VoiceCommands.parse(SongWakeWord.command("Сон, дворники в сервисное положение")).action==VoiceCommands.Action.WIPER_RAISE);
        check(VoiceCommands.parse(SongWakeWord.command("Сон, верни дворники на место")).action==VoiceCommands.Action.WIPER_PARK);
        check(VoiceCommands.parse(SongWakeWord.command("Сон, не поднимай дворники"))==null);
        check(VoiceCommands.parse("включи подогрев").field==ComfortState.Field.DRIVER_HEAT&&VoiceCommands.parse("включи подогрев").value==1);
        SongWakeSession session=new SongWakeSession();check(session.route("разговор",100)==null);
        check(session.route("Сон",1000).isEmpty());check(session.route("включи подогрев",2000).equals("включи подогрев"));
        check(session.route("включи подогрев",2100)==null);
        session.route("Сон",3000);check(session.route("верни дворники на место",8000)==null);
        session.route("Сон",9000);session.clear();check(session.route("включи подогрев",9100)==null);
        session.route("Сон",10000);check(session.route("включи подогрев",5)==null);
        System.out.println("SongWakeWordTest PASS: addressed prefix only, local raise/park, default heat and no ambient commands");
    }
}

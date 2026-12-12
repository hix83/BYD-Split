package ru.logunov.bydsplit;

public final class VoiceCommandsTest {
    private static void reject(String text){if(VoiceCommands.parse(text)!=null)throw new AssertionError("Unexpected command: "+text);}
    public static void main(String[] args){
        for(String text:new String[]{"не включи климат","если холодно включи климат","включи климат и выключи подогрев руля","включи климат завтра","поставь климат на 34","поставь климат на 16","включи подогрев водителя на 3","выключи подогрев водителя на 2","не открой багажник", "открой багажник и закрой окно","удали ошибки","включи климат; выключи климат"})reject(text);
        if(VoiceCommands.parse("Пожалуйста, включи климат!").value!=1)throw new AssertionError();
        if(VoiceCommands.parse("выключи подогрев водителя").value!=0)throw new AssertionError();
        if(VoiceCommands.parse("включи подогрев пассажира").field!=ComfortState.Field.PASSENGER_HEAT)throw new AssertionError();
        if(VoiceCommands.parse("поставь температуру на двадцать два").value!=22)throw new AssertionError();
        if(VoiceCommands.parse("поставь вентилятор на три").value!=3)throw new AssertionError();
        if(VoiceCommands.parse("какой заряд батареи").action!=VoiceCommands.Action.SOC)throw new AssertionError();
        body("Открой шторку", SongBodyControl.Target.SHADE, 1);
        body("закрой люк", SongBodyControl.Target.ROOF, 0);
        body("подними все стёкла", SongBodyControl.Target.WINDOWS, 0);
        body("открой заднее левое окно", SongBodyControl.Target.REAR_LEFT, 1);
        body("открой багажник", SongBodyControl.Target.TAILGATE, 1);
        System.out.println("VoiceCommandsTest OK");
    }
    private static void body(String phrase, SongBodyControl.Target target, int value) {
        VoiceCommands.Command command = VoiceCommands.parse(phrase);
        if (command == null || command.action != VoiceCommands.Action.BODY || command.body != target || command.value != value) {
            throw new AssertionError("Unexpected body command: " + phrase);
        }
    }
}

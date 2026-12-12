#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
test_classes=$(mktemp -d)
trap 'rm -rf "$test_classes"' EXIT
java_bin="${JAVA_HOME:+$JAVA_HOME/bin/}"
source_dir=app/src/main/java/ru/logunov/bydsplit
"${java_bin}javac" -encoding UTF-8 -d "$test_classes" \
  "$source_dir/ComfortRequests.java" "$source_dir/ComfortState.java" "$source_dir/VehicleTelemetrySnapshot.java" "$source_dir/ClimateIconState.java" \
  "$source_dir/TripTrackPoint.java" "$source_dir/TripTrackPolicy.java" "$source_dir/TpmsProtocol.java" "$source_dir/TpmsReader.java" "$source_dir/WiperService.java" "$source_dir/SongBodyControl.java" "$source_dir/SongWakeWord.java" "$source_dir/SongWakeSession.java" "$source_dir/VoiceCommands.java" \
  "$source_dir/BatteryWatchState.java" "$source_dir/BatteryImbalanceMonitor.java" "$source_dir/BatteryCellReadings.java" "$source_dir/BatteryDetailsSnapshot.java" "$source_dir/TechSnapshot.java" \
  "$source_dir/ClusterTrackText.java" "$source_dir/UpdateVersion.java" "$source_dir/EvRangeMath.java" "$source_dir/EvConsumption.java" \
  "$source_dir/StatisticsSensorDecoder.java" "$source_dir/HvBatteryPower.java" "$source_dir/BatteryPriceHistory.java" "$source_dir/TripEnergyCounter.java" "$source_dir/TripFuelCounter.java" "$source_dir/VehicleSessionState.java" "$source_dir/TripAccumulator.java" "$source_dir/FuelLedger.java" \
  "$source_dir/DmiEnergyFlow.java" "$source_dir/TemperatureRules.java" \
  "$source_dir/MusicSignal.java" "$source_dir/AmbientPalette.java" "$source_dir/AmbientLightState.java" \
  "$source_dir/MaxCallClassifier.java" "$source_dir/MaxTaskParser.java" \
  "$source_dir/HelperSession.java" "$source_dir/HelperLifetime.java" "$source_dir/VehicleSleepState.java" "$source_dir/CoolantData.java" \
  "$source_dir/DtcEcuNames.java" "$source_dir/DtcProtocol.java" "$source_dir/DtcFirmware.java" "$source_dir/DtcScanner.java" "$source_dir/DtcEraseEngine.java" "$source_dir/TelegramRoute.java" "$source_dir/TelegramSocksSocketFactory.java" "$source_dir/TelegramLink.java" "$source_dir/DtcDescriptions.java" tests/*.java
for test_file in tests/*Test.java; do
  test_class=$(basename "$test_file" .java)
  "${java_bin}java" -cp "$test_classes" "ru.logunov.bydsplit.$test_class"
done

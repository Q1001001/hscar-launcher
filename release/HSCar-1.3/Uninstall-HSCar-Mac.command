#!/bin/bash
# Двойной щелчок — удаление HSCar Launcher и возврат штатного состояния.
exec bash "$(dirname "$0")/installer/install.sh" uninstall

@echo off
rem The working tree's build, for working on Marionette itself: gradlew cliJar makes it. bin\marionette runs the
rem release built from master.
java -jar "%~dp0..\build\cli\marionette.jar" %*

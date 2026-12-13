@echo off
REM Compiles the whole program (every .java file under src) into the "out" folder (needs JDK 17 or newer)
if not exist out mkdir out
dir /s /b src\*.java > sources.txt
javac -d out @sources.txt && echo Build complete.
del sources.txt

@echo off
rem Runs the Phone Server Desktop next to this file and forwards every argument.
rem Usage from this folder:  phone-server-desktop pair 192.168.1.20 123456
rem From PowerShell:         .\phone-server-desktop.cmd pair 192.168.1.20 123456
"%~dp0phone-server-desktop.exe" %*

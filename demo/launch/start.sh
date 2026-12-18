#!/bin/sh
set -eu
cd "$(dirname "$0")"
exec java -Dfile.encoding=UTF-8 -cp 'demo/finflow-demo.jar:demo/lib/*' vip.eladmin.demo.LocalDemo

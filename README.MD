if you see
    exec /opt/java/openjdk/bin/java: exec format error

the Docker image architecture does not match the server CPU architecture.

check the server architecture first:
    uname -m

common values:
    x86_64  -> build linux/amd64
    aarch64 -> build linux/arm64
    arm64   -> build linux/arm64

to build the image directly on the target server:
    docker build -t peter-clemenza-image .

to build on an amd64 machine for an ARM server:
    docker buildx build --platform linux/arm64 -t peter-clemenza-image --load .

to build on an ARM machine for an amd64 server:
    docker buildx build --platform linux/amd64 -t peter-clemenza-image --load .

if buildx is not installed, build the image directly on the target server instead

to verify the image architecture before saving it:
    docker image inspect peter-clemenza-image --format '{{.Architecture}}/{{.Os}}'

to save image as archive
    docker save -o peter-clemenza.tar peter-clemenza-image:latest

to copy archive to server
    scp -i ssh-key.key peter-clemenza.tar user@host:/home/ubuntu/peter-clemenza

connect to server
    ssh -i /ssh-key.key user@host

to load archive 
    docker load -i peter-clemenza.tar

to copy file to server
    scp -i ssh-key.key docker-compose.yml user@host:/home/ubuntu/peter-clemenza

to run
    docker-compose up -d 

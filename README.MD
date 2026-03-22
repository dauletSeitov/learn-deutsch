to build docker image:
    docker build -t peter-clemenza-image .
    OR
    docker build --platform linux/arm64 -t peter-clemenza-image .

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

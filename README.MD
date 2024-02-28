to build docker image:
    _docker build -t gpt-qazaq-eken-image ._

to save image as archive
    docker save -o gpt-telegram-bot.tar gpt-qazaq-eken-image:latest

to copy archive to server
    scp -i ssh-key.key gpt-telegram-bot.tar user@host:/home/ubuntu/gpt-telegram-bot

connect to server
    ssh -i /ssh-key.key user@host

to load archive 
    docker load -i gpt-telegram-bot.tar

to copy file to server
    scp -i ssh-key.key docker-compose.yml user@host:/home/ubuntu/gpt-telegram-bot

docker-compose up -d 